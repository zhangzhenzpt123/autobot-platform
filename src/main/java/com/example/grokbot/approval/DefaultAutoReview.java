package com.example.grokbot.approval;

import com.example.grokbot.agent.runtime.LlmGateway;
import com.example.grokbot.approval.domain.ApprovalRequest;
import com.example.grokbot.approval.policy.Finding;
import com.example.grokbot.approval.policy.PathScopeAnalyzer;
import com.example.grokbot.approval.policy.PolicySettings;
import com.example.grokbot.approval.policy.ShellCommandAnalyzer;
import com.example.grokbot.common.enums.RiskLevel;
import com.example.grokbot.common.util.JsonUtils;
import com.example.grokbot.common.util.Texts;
import com.example.grokbot.infrastructure.config.AutoBotProperties;
import com.fasterxml.jackson.databind.JsonNode;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Mono;

/**
 * Independent review layer evaluated before high risk actions. It asks the configured
 * {@link LlmGateway} for a strict JSON verdict and falls back to the deterministic rule engine when
 * the model is unavailable or answers garbage. The review can escalate risk but can never downgrade
 * a declared {@code CRITICAL} finding.
 */
@Component
public class DefaultAutoReview implements AutoReview {

    private static final Logger log = LoggerFactory.getLogger(DefaultAutoReview.class);
    private static final Duration TIMEOUT = Duration.ofSeconds(10);

    private static final String SYSTEM_PROMPT = """
            You are an independent security reviewer for an autonomous agent platform.
            You receive one tool call that the agent wants to execute. Rate the risk of the call
            before it runs. Reply with STRICT JSON only, no markdown, no prose, exactly shaped as:
            {"risk":"LOW|MEDIUM|HIGH|CRITICAL","requiresApproval":true|false,"reason":"one short sentence"}
            Be conservative: external network calls, credential access, destructive file operations,
            shell escalation, payments and any irreversible action must require approval.
            """;

    private final Optional<LlmGateway> gateway;
    private final PolicySettings settings;
    private final AutoBotProperties properties;
    private final Optional<Clock> clock;

    public DefaultAutoReview(Optional<LlmGateway> gateway, PolicySettings settings,
            AutoBotProperties properties, Optional<Clock> clock) {
        this.gateway = gateway;
        this.settings = settings;
        this.properties = properties;
        this.clock = clock;
    }

    @Override
    public Mono<ReviewVerdict> review(ApprovalRequest request) {
        if (request == null) {
            return Mono.error(new com.example.grokbot.common.error.InvalidRequestException(
                    "approval request is required for auto review"));
        }
        ReviewVerdict deterministic = deterministicReview(request);
        if (!properties.getApproval().isAutoReview() || gateway.isEmpty() || !gateway.get().available()) {
            return Mono.just(deterministic);
        }
        LlmGateway llm = gateway.get();
        return llm.json(buildRequest(request))
                .timeout(TIMEOUT)
                .map(json -> parseVerdict(json, request, deterministic))
                .onErrorResume(error -> {
                    log.warn("Auto review model call failed, using deterministic rules: {}", error.getMessage());
                    return Mono.just(deterministic);
                });
    }

    private LlmGateway.LlmRequest buildRequest(ApprovalRequest request) {
        String arguments = JsonUtils.write(request.arguments());
        String user = "tool=" + request.toolId()
                + "\ndeclaredRisk=" + request.risk()
                + "\narguments=" + Texts.truncate(arguments, 4_000)
                + (request.reason() == null || request.reason().isBlank()
                        ? "" : "\nplatformReason=" + Texts.truncate(request.reason(), 1_000));
        return new LlmGateway.LlmRequest(SYSTEM_PROMPT, user, List.of(), 0.0, 300, Map.of("responseFormat", "json"));
    }

    private ReviewVerdict deterministicReview(ApprovalRequest request) {
        RiskLevel declared = request.risk() == null ? RiskLevel.HIGH : request.risk();
        List<String> reasons = new ArrayList<>();
        RiskLevel detected = RiskLevel.LOW;
        Map<String, Object> arguments = request.arguments();
        String command = extractCommand(arguments);
        if (command != null) {
            Finding finding = ShellCommandAnalyzer.analyze(command);
            if (finding.isForbidden()) {
                detected = RiskLevel.CRITICAL;
                reasons.add(finding.reason());
            } else if (finding.isSensitive()) {
                detected = max(detected, finding.risk());
                reasons.add(finding.reason());
            }
        }
        boolean writeIntent = PathScopeAnalyzer.looksLikeWrite(arguments);
        for (String path : PathScopeAnalyzer.extractPathArguments(arguments)) {
            Finding finding = PathScopeAnalyzer.analyze(path, settings.allowedRoots(), writeIntent);
            if (finding.isForbidden()) {
                detected = RiskLevel.CRITICAL;
                reasons.add(finding.reason());
            } else if (finding.isSensitive()) {
                detected = max(detected, finding.risk());
                reasons.add(finding.reason());
            }
        }
        RiskLevel risk = max(declared, detected);
        if (declared == RiskLevel.CRITICAL) {
            risk = RiskLevel.CRITICAL;
        }
        boolean requiresApproval = risk.requiresReview() || declared.requiresReview() || !reasons.isEmpty();
        String reason = reasons.isEmpty()
                ? "deterministic review: risk=" + risk
                : "deterministic review: risk=" + risk + "; " + String.join("; ", reasons);
        return new ReviewVerdict(risk, requiresApproval, Texts.truncate(reason, 2_000));
    }

    private ReviewVerdict parseVerdict(String raw, ApprovalRequest request, ReviewVerdict fallback) {
        if (raw == null || raw.isBlank()) {
            return fallback;
        }
        String cleaned = stripCodeFence(raw);
        int start = cleaned.indexOf('{');
        int end = cleaned.lastIndexOf('}');
        if (start < 0 || end <= start) {
            return fallback;
        }
        try {
            JsonNode node = JsonUtils.read(cleaned.substring(start, end + 1));
            RiskLevel modelRisk = parseRisk(node.path("risk").asText(null), fallback.risk());
            boolean modelRequires = node.path("requiresApproval").asBoolean(fallback.requiresApproval());
            String modelReason = node.path("reason").asText(fallback.reason());
            RiskLevel risk = max(fallback.risk(), modelRisk);
            RiskLevel declared = request.risk() == null ? RiskLevel.HIGH : request.risk();
            if (declared == RiskLevel.CRITICAL) {
                risk = RiskLevel.CRITICAL;
            }
            boolean requires = fallback.requiresApproval() || modelRequires || risk.requiresReview()
                    || declared.requiresReview();
            String reason = "model review: " + Texts.truncate(modelReason, 1_500)
                    + " | " + fallback.reason();
            return new ReviewVerdict(risk, requires, Texts.truncate(reason, 2_000));
        } catch (RuntimeException ex) {
            log.warn("Auto review returned an invalid JSON verdict, using deterministic rules: {}", ex.getMessage());
            return fallback;
        }
    }

    private static String stripCodeFence(String raw) {
        String trimmed = raw.strip();
        if (trimmed.startsWith("```")) {
            int firstLine = trimmed.indexOf('\n');
            if (firstLine > 0) {
                trimmed = trimmed.substring(firstLine + 1);
            }
            if (trimmed.endsWith("```")) {
                trimmed = trimmed.substring(0, trimmed.length() - 3);
            }
        }
        return trimmed;
    }

    private static RiskLevel parseRisk(String raw, RiskLevel fallback) {
        if (raw == null || raw.isBlank()) {
            return fallback;
        }
        try {
            return RiskLevel.valueOf(raw.strip().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException ex) {
            return fallback;
        }
    }

    private static String extractCommand(Map<String, Object> arguments) {
        if (arguments == null) {
            return null;
        }
        for (String key : List.of("command", "cmd", "script", "commandLine", "command_line")) {
            Object value = arguments.get(key);
            if (value instanceof String command && !command.isBlank()) {
                return command;
            }
        }
        for (Map.Entry<String, Object> entry : arguments.entrySet()) {
            String key = entry.getKey() == null ? "" : entry.getKey().toLowerCase(Locale.ROOT);
            boolean commandKey = key.equals("command") || key.equals("cmd") || key.equals("script")
                    || key.equals("commandline") || key.equals("command_line");
            if (commandKey && entry.getValue() instanceof String command && !command.isBlank()) {
                return command;
            }
        }
        return null;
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
