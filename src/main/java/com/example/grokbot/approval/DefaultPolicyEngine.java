package com.example.grokbot.approval;

import com.example.grokbot.approval.domain.ApprovalRequest;
import com.example.grokbot.approval.policy.Finding;
import com.example.grokbot.approval.policy.PathScopeAnalyzer;
import com.example.grokbot.approval.policy.PolicySettings;
import com.example.grokbot.approval.policy.ShellCommandAnalyzer;
import com.example.grokbot.common.enums.RiskLevel;
import com.example.grokbot.common.error.InvalidRequestException;
import com.example.grokbot.common.util.Texts;
import com.example.grokbot.tool.ToolPolicy;
import com.example.grokbot.tool.domain.PolicyDecision;
import com.example.grokbot.tool.domain.ToolCategory;
import com.example.grokbot.tool.domain.ToolDefinition;
import com.example.grokbot.tool.domain.ToolExecutionContext;
import com.example.grokbot.tool.domain.ToolInvocation;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Mono;

/**
 * Default code level policy gate for every tool invocation.
 *
 * <p>Risk matrix:
 * <ul>
 *   <li>LOW: allow unless a deny list or dangerous pattern matches.</li>
 *   <li>MEDIUM: allow unless a sensitive pattern (privilege escalation, credentials, network
 *       egress, writes outside the workspace, deny list) matches, then require approval.</li>
 *   <li>HIGH / CRITICAL: Auto Review, then human approval, unless an active scoped grant exists.</li>
 * </ul>
 *
 * <p>Forbidden patterns (e.g. {@code rm -rf /}, {@code curl | sh}, credential exfiltration) are
 * denied in code and can never be approved away.
 */
@Component
public class DefaultPolicyEngine implements ToolPolicy {

    private static final Logger log = LoggerFactory.getLogger(DefaultPolicyEngine.class);
    private static final Set<String> COMMAND_KEYS = Set.of("command", "cmd", "script", "commandline", "command_line");
    private static final int MAX_SCAN_CHARS = 8_000;

    private final PolicySettings settings;
    private final Optional<ApprovalService> approvalService;
    private final Optional<AutoReview> autoReview;
    private final Optional<Clock> clock;

    public DefaultPolicyEngine(PolicySettings settings, Optional<ApprovalService> approvalService,
            Optional<AutoReview> autoReview, Optional<Clock> clock) {
        this.settings = settings;
        this.approvalService = approvalService;
        this.autoReview = autoReview;
        this.clock = clock;
    }

    @Override
    public Mono<PolicyDecision> evaluate(ToolInvocation invocation, ToolDefinition definition) {
        return Mono.defer(() -> {
            if (invocation == null || invocation.toolId() == null || invocation.toolId().isBlank()) {
                return Mono.error(new InvalidRequestException("toolId is required for a tool invocation"));
            }
            if (definition != null && !definition.enabled()) {
                return Mono.just(PolicyDecision.deny("tool '" + invocation.toolId() + "' is disabled"));
            }
            ToolExecutionContext context = invocation.context();
            String userId = context == null ? null : context.userId();
            String botId = context == null ? null : context.botId();
            String toolId = definition != null && definition.toolId() != null
                    ? definition.toolId() : invocation.toolId();
            Map<String, Object> arguments = invocation.arguments();

            String denyReason = settings.denyReason(userId, scanText(arguments));
            if (denyReason != null) {
                return Mono.just(PolicyDecision.deny("deny list match: " + denyReason));
            }

            RiskLevel declaredRisk = definition == null || definition.risk() == null
                    ? RiskLevel.MEDIUM : definition.risk();
            RiskLevel risk = declaredRisk;
            boolean sensitive = false;
            List<String> reasons = new ArrayList<>();

            String command = extractCommand(arguments);
            if (command != null) {
                Finding finding = ShellCommandAnalyzer.analyze(command);
                if (finding.isForbidden()) {
                    return Mono.just(PolicyDecision.deny(
                            "dangerous shell command blocked: " + finding.reason()));
                }
                if (finding.isSensitive()) {
                    sensitive = true;
                    risk = max(risk, finding.risk());
                    reasons.add(finding.reason());
                }
            }

            boolean writeIntent = isWriteIntent(toolId, definition, arguments);
            for (String path : PathScopeAnalyzer.extractPathArguments(arguments)) {
                Finding finding = PathScopeAnalyzer.analyze(path, settings.allowedRoots(), writeIntent);
                if (finding.isForbidden()) {
                    return Mono.just(PolicyDecision.deny("unsafe path blocked: " + finding.reason()));
                }
                if (finding.isSensitive()) {
                    sensitive = true;
                    risk = max(risk, finding.risk());
                    reasons.add(finding.reason());
                }
            }

            boolean requiresApproval = risk.requiresReview() || sensitive;
            if (!requiresApproval) {
                return Mono.just(PolicyDecision.allow("risk=" + risk
                        + (reasons.isEmpty() ? "" : "; " + String.join("; ", reasons))));
            }

            Mono<Boolean> granted = approvalService
                    .map(service -> service.hasActiveGrant(userId, botId, toolId, arguments)
                            .onErrorResume(error -> {
                                log.warn("Grant lookup failed for tool {}: {}", toolId, error.getMessage());
                                return Mono.just(false);
                            }))
                    .orElse(Mono.just(false));
            RiskLevel effectiveRisk = risk;
            String riskSummary = "risk=" + effectiveRisk
                    + (reasons.isEmpty() ? "" : "; " + String.join("; ", reasons));
            return granted.flatMap(hasGrant -> {
                if (hasGrant) {
                    return Mono.just(PolicyDecision.allow("scoped approval grant for tool " + toolId));
                }
                return reviewAndRequire(invocation, context, userId, botId, toolId, arguments,
                        effectiveRisk, riskSummary);
            });
        });
    }

    private Mono<PolicyDecision> reviewAndRequire(ToolInvocation invocation, ToolExecutionContext context,
            String userId, String botId, String toolId, Map<String, Object> arguments, RiskLevel risk,
            String riskSummary) {
        Instant now = Instant.now(clock.orElse(Clock.systemUTC()));
        ApprovalRequest probe = new ApprovalRequest(null, userId, botId,
                context == null ? null : context.taskId(), context == null ? null : context.runId(),
                toolId, arguments, riskSummary, risk, "PENDING", null, null, null, now, null);
        Mono<AutoReview.ReviewVerdict> verdict;
        if (autoReview.isPresent()) {
            verdict = autoReview.get().review(probe)
                    .timeout(Duration.ofSeconds(10))
                    .onErrorResume(error -> {
                        log.warn("Auto review failed for tool {}, requiring approval: {}", toolId, error.getMessage());
                        return Mono.just(new AutoReview.ReviewVerdict(risk, true, riskSummary));
                    });
        } else {
            verdict = Mono.just(new AutoReview.ReviewVerdict(risk, true, riskSummary));
        }
        return verdict.flatMap(review -> {
            // Auto review may escalate but must never downgrade the declared risk.
            RiskLevel effectiveRisk = max(risk, review.risk());
            String reason = buildApprovalReason(toolId, effectiveRisk, riskSummary, review);
            if (approvalService.isEmpty()) {
                return Mono.just(PolicyDecision.requireApproval(null,
                        reason + " (approval service unavailable: fail closed)"));
            }
            ApprovalRequest command = new ApprovalRequest(null, userId, botId,
                    context == null ? null : context.taskId(), context == null ? null : context.runId(),
                    toolId, arguments, reason, effectiveRisk, "PENDING", null, null, null, now, null);
            return approvalService.get().request(command)
                    .map(saved -> PolicyDecision.requireApproval(saved.approvalId(), reason))
                    .onErrorResume(error -> {
                        log.warn("Unable to persist approval request for tool {}: {}", toolId, error.getMessage());
                        return Mono.just(PolicyDecision.requireApproval(null,
                                reason + " (approval persistence failed: fail closed)"));
                    });
        });
    }

    private static String buildApprovalReason(String toolId, RiskLevel risk, String riskSummary,
            AutoReview.ReviewVerdict review) {
        StringBuilder builder = new StringBuilder("approval required for tool ").append(toolId)
                .append(": ").append(riskSummary);
        if (review.risk() != null && review.risk().ordinal() > risk.ordinal()) {
            builder.append("; auto review escalated to ").append(review.risk());
        }
        if (review.reason() != null && !review.reason().isBlank()) {
            builder.append("; auto review: ").append(review.reason());
        }
        return Texts.truncate(builder.toString(), 2_000);
    }

    private static String scanText(Map<String, Object> arguments) {
        StringBuilder builder = new StringBuilder();
        appendScan(builder, arguments, 0);
        return builder.length() > MAX_SCAN_CHARS
                ? builder.substring(0, MAX_SCAN_CHARS) : builder.toString();
    }

    private static void appendScan(StringBuilder builder, Object node, int depth) {
        if (node == null || depth > 5 || builder.length() >= MAX_SCAN_CHARS) {
            return;
        }
        if (node instanceof Map<?, ?> map) {
            for (Map.Entry<?, ?> entry : map.entrySet()) {
                builder.append(entry.getKey()).append('=');
                appendScan(builder, entry.getValue(), depth + 1);
                builder.append('\n');
            }
            return;
        }
        if (node instanceof Iterable<?> iterable) {
            for (Object item : iterable) {
                appendScan(builder, item, depth + 1);
                builder.append('\n');
            }
            return;
        }
        builder.append(node);
    }

    private static String extractCommand(Map<String, Object> arguments) {
        if (arguments == null) {
            return null;
        }
        for (Map.Entry<String, Object> entry : arguments.entrySet()) {
            String key = entry.getKey() == null ? "" : entry.getKey().toLowerCase(Locale.ROOT);
            if (!COMMAND_KEYS.contains(key)) {
                continue;
            }
            if (entry.getValue() instanceof String command && !command.isBlank()) {
                return command;
            }
            if (entry.getValue() instanceof List<?> list) {
                List<String> parts = new ArrayList<>();
                for (Object part : list) {
                    if (part != null) {
                        parts.add(String.valueOf(part));
                    }
                }
                if (!parts.isEmpty()) {
                    return String.join(" ", parts);
                }
            }
        }
        return null;
    }

    private static boolean isWriteIntent(String toolId, ToolDefinition definition, Map<String, Object> arguments) {
        ToolCategory category = definition == null ? null : definition.category();
        boolean filesystem = category == ToolCategory.FILESYSTEM || category == ToolCategory.SHELL;
        String id = toolId == null ? "" : toolId.toLowerCase(Locale.ROOT);
        boolean writeTool = id.contains("write") || id.contains("create") || id.contains("upload")
                || id.contains("save") || id.contains("delete") || id.contains("append")
                || id.contains("mkdir") || id.contains("move") || id.contains("copy")
                || id.contains("rename") || id.contains("edit");
        return filesystem && (writeTool || PathScopeAnalyzer.looksLikeWrite(arguments));
    }

    private static RiskLevel max(RiskLevel left, RiskLevel right) {
        if (left == null) {
            return right;
        }
        if (right == null) {
            return left;
        }
        return left.ordinal() >= right.ordinal() ? left : right;
    }
}
