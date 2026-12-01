package com.example.grokbot.approval;

import com.example.grokbot.approval.domain.ApprovalRequest;
import com.example.grokbot.approval.domain.ApprovalRule;
import com.example.grokbot.approval.repository.ApprovalRepository;
import com.example.grokbot.approval.repository.ApprovalRuleRepository;
import com.example.grokbot.common.enums.ApprovalDecision;
import com.example.grokbot.common.enums.PlatformEventType;
import com.example.grokbot.common.enums.RiskLevel;
import com.example.grokbot.common.error.ConflictException;
import com.example.grokbot.common.error.InvalidRequestException;
import com.example.grokbot.common.error.NotFoundException;
import com.example.grokbot.common.util.Ids;
import com.example.grokbot.common.util.JsonUtils;
import com.example.grokbot.event.EventPayloadKeys;
import com.example.grokbot.event.PlatformEventService;
import com.example.grokbot.event.domain.PlatformEvent;
import com.example.grokbot.infrastructure.config.AutoBotProperties;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

/**
 * Default human-in-the-loop approval center.
 *
 * <p>Lifecycle: a request is persisted as {@code PENDING} with a TTL and an
 * {@code APPROVAL_REQUIRED} event. A human decision moves it to {@code APPROVED} or {@code DENIED};
 * {@code ALLOW_ALWAYS} additionally materialises a narrowly scoped {@link ApprovalRule} (tool +
 * argument pattern / command + path scope + TTL). There is no "allow everything" grant.
 */
@Component
public class DefaultApprovalService implements ApprovalService {

    private static final Logger log = LoggerFactory.getLogger(DefaultApprovalService.class);
    private static final String PENDING = "PENDING";
    private static final String APPROVED = "APPROVED";
    private static final String DENIED = "DENIED";
    private static final String CANCELLED = "CANCELLED";
    private static final Duration DEFAULT_TTL = Duration.ofMinutes(30);
    private static final Duration DEFAULT_GRANT_TTL = Duration.ofDays(7);
    private static final int BATCH = 200;
    private static final List<String> PATH_KEYS = List.of("path", "file", "filepath", "filename",
            "directory", "dir", "folder", "target", "output", "destination", "cwd");
    private static final List<String> COMMAND_KEYS = List.of("command", "cmd", "script", "commandline",
            "command_line");

    private record Resolved(ApprovalRequest request, String ruleId) {
    }

    private final ApprovalRepository approvalRepository;
    private final ApprovalRuleRepository ruleRepository;
    private final AutoBotProperties properties;
    private final Optional<PlatformEventService> events;
    private final Optional<Clock> clock;

    public DefaultApprovalService(ApprovalRepository approvalRepository,
            ApprovalRuleRepository ruleRepository, AutoBotProperties properties,
            Optional<PlatformEventService> events, Optional<Clock> clock) {
        this.approvalRepository = approvalRepository;
        this.ruleRepository = ruleRepository;
        this.properties = properties;
        this.events = events;
        this.clock = clock;
    }

    @Override
    public Mono<ApprovalRequest> request(ApprovalRequest command) {
        return Mono.defer(() -> {
            if (command == null) {
                return Mono.error(new InvalidRequestException("approval request is required"));
            }
            if (isBlank(command.userId())) {
                return Mono.error(new InvalidRequestException("approval userId is required"));
            }
            if (isBlank(command.toolId())) {
                return Mono.error(new InvalidRequestException("approval toolId is required"));
            }
            Instant now = now();
            String approvalId = isBlank(command.approvalId()) ? Ids.newId("appr") : command.approvalId();
            Instant createdAt = command.createdAt() == null ? now : command.createdAt();
            Instant expiresAt = command.expiresAt() == null ? now.plus(ttl()) : command.expiresAt();
            String status = isBlank(command.status()) ? PENDING : command.status();
            ApprovalRequest request = new ApprovalRequest(approvalId, command.userId(), command.botId(),
                    command.taskId(), command.runId(), command.toolId(), command.arguments(),
                    command.reason(), command.risk() == null ? RiskLevel.HIGH : command.risk(), status,
                    command.decision(), command.decidedBy(), expiresAt, createdAt, command.decidedAt());
            return approvalRepository.save(request).flatMap(saved -> {
                Map<String, Object> payload = new LinkedHashMap<>();
                payload.put(EventPayloadKeys.APPROVAL_ID, saved.approvalId());
                payload.put(EventPayloadKeys.TOOL_ID, saved.toolId());
                putIfPresent(payload, EventPayloadKeys.BOT_ID, saved.botId());
                putIfPresent(payload, EventPayloadKeys.TASK_ID, saved.taskId());
                putIfPresent(payload, EventPayloadKeys.REASON, saved.reason());
                payload.put("risk", saved.risk().name());
                payload.put("status", saved.status());
                return emit(saved, PlatformEventType.APPROVAL_REQUIRED, payload);
            });
        });
    }

    @Override
    public Mono<ApprovalRequest> decide(String approvalId, ApprovalDecision decision, String decidedBy) {
        return Mono.defer(() -> {
            if (isBlank(approvalId)) {
                return Mono.error(new InvalidRequestException("approvalId is required"));
            }
            if (decision == null) {
                return Mono.error(new InvalidRequestException("decision is required"));
            }
            Instant now = now();
            String actor = isBlank(decidedBy) ? "system" : decidedBy;
            return approvalRepository.findById(approvalId)
                    .switchIfEmpty(Mono.error(new NotFoundException("approval", approvalId)))
                    .flatMap(request -> {
                        if (!request.isPending()) {
                            return Mono.<ApprovalRequest>error(new ConflictException(
                                    "approval " + approvalId + " is already " + request.status()));
                        }
                        if (request.expiresAt() != null && now.isAfter(request.expiresAt())) {
                            return approvalRepository.cancel(approvalId, now)
                                    .flatMap(ignored -> Mono.<ApprovalRequest>error(new ConflictException(
                                            "approval " + approvalId + " expired at " + request.expiresAt())));
                        }
                        String status = decision == ApprovalDecision.DENY ? DENIED : APPROVED;
                        return approvalRepository.markDecided(approvalId, decision.name(), actor, now)
                                .flatMap(updated -> {
                                    if (!Boolean.TRUE.equals(updated)) {
                                        return Mono.<ApprovalRequest>error(new ConflictException(
                                                "approval " + approvalId + " was resolved concurrently"));
                                    }
                                    ApprovalRequest resolved = new ApprovalRequest(request.approvalId(),
                                            request.userId(), request.botId(), request.taskId(),
                                            request.runId(), request.toolId(), request.arguments(),
                                            request.reason(), request.risk(), status, decision, actor,
                                            request.expiresAt(), request.createdAt(), now);
                                    return Mono.just(resolved);
                                })
                                .flatMap(resolved -> decision == ApprovalDecision.ALLOW_ALWAYS
                                        ? createGrant(resolved, now)
                                                .map(rule -> new Resolved(resolved, rule.ruleId()))
                                        : Mono.just(new Resolved(resolved, null)))
                                .flatMap(resolved -> {
                                    Map<String, Object> payload = new LinkedHashMap<>();
                                    payload.put(EventPayloadKeys.APPROVAL_ID, resolved.request().approvalId());
                                    payload.put(EventPayloadKeys.TOOL_ID, resolved.request().toolId());
                                    putIfPresent(payload, EventPayloadKeys.TASK_ID, resolved.request().taskId());
                                    payload.put("decision", decision.name());
                                    payload.put("decidedBy", actor);
                                    payload.put("status", resolved.request().status());
                                    putIfPresent(payload, "ruleId", resolved.ruleId());
                                    return emit(resolved.request(), PlatformEventType.APPROVAL_COMPLETED,
                                            payload);
                                });
                    });
        });
    }

    @Override
    public Mono<ApprovalRequest> get(String approvalId) {
        return approvalRepository.findById(approvalId)
                .switchIfEmpty(Mono.error(new NotFoundException("approval", approvalId)));
    }

    @Override
    public Mono<List<ApprovalRequest>> pending(String userId) {
        if (isBlank(userId)) {
            return Mono.error(new InvalidRequestException("userId is required"));
        }
        return approvalRepository.findPending(userId, BATCH).collectList();
    }

    @Override
    public Mono<ApprovalRequest> cancel(String approvalId) {
        return Mono.defer(() -> {
            Instant now = now();
            return approvalRepository.findById(approvalId)
                    .switchIfEmpty(Mono.error(new NotFoundException("approval", approvalId)))
                    .flatMap(request -> {
                        if (!request.isPending()) {
                            return Mono.<ApprovalRequest>error(new ConflictException(
                                    "approval " + approvalId + " is already " + request.status()));
                        }
                        return approvalRepository.cancel(approvalId, now)
                                .flatMap(updated -> {
                                    if (!Boolean.TRUE.equals(updated)) {
                                        return Mono.<ApprovalRequest>error(new ConflictException(
                                                "approval " + approvalId + " was resolved concurrently"));
                                    }
                                    return Mono.just(new ApprovalRequest(request.approvalId(),
                                            request.userId(), request.botId(), request.taskId(),
                                            request.runId(), request.toolId(), request.arguments(),
                                            request.reason(), request.risk(), CANCELLED, request.decision(),
                                            request.decidedBy(), request.expiresAt(), request.createdAt(),
                                            now));
                                });
                    });
        });
    }

    @Override
    public Mono<Integer> expirePending(Instant now) {
        Instant reference = now == null ? now() : now;
        return expireBatch(reference)
                .flatMap(count -> ruleRepository.deleteExpired(reference).thenReturn(count));
    }

    private Mono<Integer> expireBatch(Instant now) {
        return approvalRepository.findExpired(now, BATCH).collectList().flatMap(expired -> {
            if (expired.isEmpty()) {
                return Mono.just(0);
            }
            return Flux.fromIterable(expired)
                    .concatMap(request -> approvalRepository.cancel(request.approvalId(), now))
                    .count()
                    .flatMap(cancelled -> cancelled == 0
                            ? Mono.just(0)
                            : expireBatch(now).map(rest -> cancelled.intValue() + rest));
        });
    }

    @Override
    public Mono<Boolean> hasActiveGrant(String userId, String botId, String toolId,
            Map<String, Object> arguments) {
        if (isBlank(userId) || isBlank(toolId)) {
            return Mono.just(false);
        }
        Map<String, Object> args = arguments == null ? Map.of() : arguments;
        return ruleRepository.findActive(userId, botId, toolId, now())
                .collectList()
                .map(rules -> rules.stream().anyMatch(rule -> matchesGrant(rule, args)))
                .onErrorResume(error -> {
                    log.warn("Unable to read approval grants for user {}: {}", userId, error.getMessage());
                    return Mono.just(false);
                });
    }

    private Mono<ApprovalRule> createGrant(ApprovalRequest request, Instant now) {
        Map<String, Object> arguments = request.arguments() == null ? Map.of() : request.arguments();
        String command = extractCommand(arguments);
        String path = extractPath(arguments);
        String argumentPattern;
        List<String> allowedCommands;
        if (command != null) {
            // Shell style grant: the exact command only, never a broad shell allow.
            argumentPattern = Pattern.quote(command);
            allowedCommands = List.of(command);
        } else if (path != null) {
            // Filesystem grant: narrowed by the path scope below instead of exact arguments.
            argumentPattern = null;
            allowedCommands = List.of();
        } else if (!arguments.isEmpty()) {
            // Any other tool: the exact argument payload only.
            argumentPattern = Pattern.quote(canonicalArguments(arguments));
            allowedCommands = List.of();
        } else {
            // A no-argument tool can be granted for this tool only: nothing broader is allowed.
            argumentPattern = null;
            allowedCommands = List.of();
        }
        String pathScope = path == null ? null : pathScopeOf(path);
        Map<String, Object> metadata = new LinkedHashMap<>();
        metadata.put("source", "approval");
        metadata.put("approvalId", request.approvalId());
        metadata.put("risk", request.risk().name());
        putIfPresent(metadata, "taskId", request.taskId());
        ApprovalRule rule = new ApprovalRule(Ids.newId("rule"), request.userId(), request.botId(),
                request.toolId(), argumentPattern, pathScope, allowedCommands, metadata, now,
                now.plus(grantTtl()));
        return ruleRepository.save(rule);
    }

    private boolean matchesGrant(ApprovalRule rule, Map<String, Object> arguments) {
        if (rule == null || !rule.isActive(now())) {
            return false;
        }
        String command = extractCommand(arguments);
        String path = extractPath(arguments);
        boolean constrained = false;
        if (!rule.allowedCommands().isEmpty()) {
            constrained = true;
            boolean commandMatches = command != null
                    && rule.allowedCommands().stream().anyMatch(allowed -> allowed.equals(command));
            if (!commandMatches) {
                return false;
            }
        }
        if (rule.argumentPattern() != null && !rule.argumentPattern().isBlank()) {
            constrained = true;
            String canonical = canonicalArguments(arguments);
            try {
                if (!Pattern.compile(rule.argumentPattern()).matcher(canonical).find()) {
                    return false;
                }
            } catch (PatternSyntaxException ex) {
                return false;
            }
        }
        if (rule.pathScope() != null && !rule.pathScope().isBlank()) {
            constrained = true;
            if (path == null) {
                return false;
            }
            try {
                Path scope = Path.of(rule.pathScope()).toAbsolutePath().normalize();
                Path candidate = Path.of(path).toAbsolutePath().normalize();
                if (!candidate.startsWith(scope)) {
                    return false;
                }
            } catch (InvalidPathException ex) {
                return false;
            }
        }
        // A grant without any constraint only covers invocations that carry no arguments at all.
        return constrained || arguments.isEmpty();
    }

    private static String canonicalArguments(Map<String, Object> arguments) {
        String command = extractCommand(arguments);
        if (command != null) {
            return command;
        }
        return JsonUtils.write(new TreeMap<>(arguments));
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

    private static String extractPath(Map<String, Object> arguments) {
        if (arguments == null) {
            return null;
        }
        for (Map.Entry<String, Object> entry : arguments.entrySet()) {
            String key = entry.getKey() == null ? "" : entry.getKey().toLowerCase(Locale.ROOT);
            boolean pathKey = PATH_KEYS.stream().anyMatch(key::contains);
            if (pathKey && entry.getValue() instanceof String path && !path.isBlank()
                    && !path.contains("://")) {
                return path;
            }
        }
        return null;
    }

    private static String pathScopeOf(String path) {
        try {
            Path resolved = Path.of(path).toAbsolutePath().normalize();
            Path parent = resolved.getParent();
            return parent == null ? resolved.toString() : parent.toString();
        } catch (InvalidPathException ex) {
            return path;
        }
    }

    private Mono<ApprovalRequest> emit(ApprovalRequest saved, PlatformEventType type,
            Map<String, Object> payload) {
        if (events.isEmpty()) {
            return Mono.just(saved);
        }
        return events.get()
                .emit(saved.userId(), saved.botId(), saved.taskId(), saved.runId(), null, null, type, payload)
                .onErrorResume(error -> {
                    log.warn("Unable to publish {} for approval {}: {}", type, saved.approvalId(),
                            error.getMessage());
                    return Mono.<PlatformEvent>empty();
                })
                .thenReturn(saved);
    }

    private static void putIfPresent(Map<String, Object> target, String key, Object value) {
        if (value != null) {
            target.put(key, value);
        }
    }

    private Instant now() {
        return Instant.now(clock.orElse(Clock.systemUTC()));
    }

    private Duration ttl() {
        Duration value = properties.getApproval().getTtl();
        return value == null || value.isZero() || value.isNegative() ? DEFAULT_TTL : value;
    }

    private Duration grantTtl() {
        Duration value = properties.getApproval().getGrantTtl();
        return value == null || value.isZero() || value.isNegative() ? DEFAULT_GRANT_TTL : value;
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }
}
