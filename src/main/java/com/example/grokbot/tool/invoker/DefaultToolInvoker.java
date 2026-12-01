package com.example.grokbot.tool.invoker;

import com.example.grokbot.approval.ApprovalService;
import com.example.grokbot.common.enums.ApprovalDecision;
import com.example.grokbot.common.enums.PlatformEventType;
import com.example.grokbot.common.error.InvalidRequestException;
import com.example.grokbot.common.error.NotFoundException;
import com.example.grokbot.common.util.Ids;
import com.example.grokbot.event.EventPayloadKeys;
import com.example.grokbot.event.PlatformEventService;
import com.example.grokbot.tool.ToolExecutor;
import com.example.grokbot.tool.ToolInvoker;
import com.example.grokbot.tool.ToolPolicy;
import com.example.grokbot.tool.ToolRegistry;
import com.example.grokbot.tool.config.ToolProperties;
import com.example.grokbot.tool.domain.PolicyDecision;
import com.example.grokbot.tool.domain.ToolDefinition;
import com.example.grokbot.tool.domain.ToolExecutionResult;
import com.example.grokbot.tool.domain.ToolInvocation;
import com.example.grokbot.tool.executor.ToolExecutorCatalog;
import com.example.grokbot.tool.idempotency.IdempotencyStore;
import com.example.grokbot.tool.support.ToolResultCompressor;
import com.example.grokbot.tool.idempotency.IdempotencyStore.IdempotentRecord;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;

/**
 * Single entry point for tool execution. Order of operations: tenant validation, definition and
 * executor resolution, idempotency claim, policy evaluation (via the optional {@link ToolPolicy}
 * port), approval suspension, sandboxed execution, duration accounting, event emission and audit
 * logging. Approval requests are owned by the approval module: when the policy returns
 * REQUIRE_APPROVAL with an approval id this service only suspends the invocation and never creates a
 * second request. Without any policy bean the safe default is risk &lt; HIGH allowed and HIGH/CRITICAL
 * suspended for human approval.
 */
@Service
public class DefaultToolInvoker implements ToolInvoker {

    private static final Logger log = LoggerFactory.getLogger(DefaultToolInvoker.class);
    private static final Duration SUSPENDED_TTL = Duration.ofHours(24);

    private final ToolRegistry registry;
    private final ToolExecutorCatalog executors;
    private final ObjectProvider<ToolPolicy> policies;
    private final ObjectProvider<PlatformEventService> events;
    private final ObjectProvider<ApprovalService> approvalService;
    private final IdempotencyStore idempotencyStore;
    private final ToolProperties properties;
    private final ConcurrentHashMap<String, SuspendedInvocation> suspendedInvocations = new ConcurrentHashMap<>();

    public DefaultToolInvoker(ToolRegistry registry, ToolExecutorCatalog executors,
            ObjectProvider<ToolPolicy> policies, ObjectProvider<PlatformEventService> events,
            ObjectProvider<ApprovalService> approvalService, IdempotencyStore idempotencyStore,
            ToolProperties properties) {
        this.registry = registry;
        this.executors = executors;
        this.policies = policies;
        this.events = events;
        this.approvalService = approvalService;
        this.idempotencyStore = idempotencyStore;
        this.properties = properties;
    }

    @Override
    public Mono<ToolExecutionResult> invoke(ToolInvocation invocation) {
        return Mono.defer(() -> {
            String userId = validateTenant(invocation);
            long requestStart = System.nanoTime();
            emitStarted(userId, invocation);
            return registry.get(invocation.toolId())
                    .switchIfEmpty(Mono.error(new NotFoundException("tool", invocation.toolId())))
                    .flatMap(definition -> {
                        if (!definition.enabled()) {
                            return Mono.just(withDuration(ToolExecutionResult.failure(
                                    "Tool is disabled: " + definition.toolId()), requestStart));
                        }
                        ToolExecutor executor = executors.get(definition.toolId());
                        if (executor == null || !executor.available()) {
                            return Mono.just(withDuration(ToolExecutionResult.failure(
                                    "Tool executor is not available: " + definition.toolId()), requestStart));
                        }
                        return run(invocation, userId, definition, executor, requestStart, false);
                    })
                    .doOnNext(result -> audit(userId, invocation, result, requestStart))
                    .doOnNext(result -> emitCompleted(userId, invocation, result));
        });
    }

    @Override
    public Mono<ToolExecutionResult> resume(String approvalId, ApprovalDecision decision) {
        return Mono.defer(() -> {
            if (approvalId == null || approvalId.isBlank()) {
                return Mono.error(new InvalidRequestException("approvalId is required to resume a tool call"));
            }
            SuspendedInvocation suspended = suspendedInvocations.remove(approvalId);
            if (suspended == null) {
                return Mono.error(new NotFoundException("suspended tool invocation", approvalId));
            }
            if (suspended.createdAt() != null
                    && suspended.createdAt().isBefore(Instant.now().minus(SUSPENDED_TTL))) {
                return Mono.error(new NotFoundException("suspended tool invocation", approvalId));
            }
            long requestStart = System.nanoTime();
            return resolveDecision(approvalId, decision).flatMap(effective -> {
                emitApprovalCompleted(suspended, effective);
                if (effective != ApprovalDecision.ALLOW_ONCE && effective != ApprovalDecision.ALLOW_ALWAYS) {
                    return Mono.just(withDuration(ToolExecutionResult.denied(
                            "Approval denied for tool " + suspended.definition().toolId()), requestStart));
                }
                ToolExecutor executor = executors.get(suspended.definition().toolId());
                if (executor == null || !executor.available()) {
                    return Mono.just(withDuration(ToolExecutionResult.failure(
                            "Tool executor is not available: " + suspended.definition().toolId()),
                            requestStart));
                }
                return run(suspended.invocation(), suspended.userId(), suspended.definition(), executor,
                        requestStart, true);
            })
            .doOnNext(result -> audit(suspended.userId(), suspended.invocation(), result, requestStart))
            .doOnNext(result -> emitCompleted(suspended.userId(), suspended.invocation(), result));
        });
    }

    /** Drops approvals that were never decided so the suspended map cannot grow forever. */
    @Scheduled(fixedDelayString = "${grokbot.approval.suspended-prune-ms:600000}")
    public void pruneSuspendedInvocations() {
        Instant cutoff = Instant.now().minus(SUSPENDED_TTL);
        suspendedInvocations.entrySet().removeIf(entry -> {
            Instant created = entry.getValue().createdAt();
            return created != null && created.isBefore(cutoff);
        });
    }

    private Mono<ToolExecutionResult> run(ToolInvocation invocation, String userId,
            ToolDefinition definition, ToolExecutor executor, long requestStart, boolean approved) {
        String idempotencyKey = invocation.idempotencyKey();
        if (idempotencyKey == null || idempotencyKey.isBlank()) {
            return evaluateOrExecute(invocation, userId, definition, executor, requestStart, approved);
        }
        Instant now = Instant.now();
        IdempotentRecord record = new IdempotentRecord(userId, idempotencyKey, definition.toolId(),
                IdempotencyStore.STATUS_IN_PROGRESS, null, now,
                now.plus(properties.getIdempotency().getTtl()));
        return idempotencyStore.claim(record).flatMap(claimed -> {
            if (!Boolean.TRUE.equals(claimed)) {
                return replayIdempotentResult(userId, idempotencyKey, requestStart);
            }
            return evaluateOrExecute(invocation, userId, definition, executor, requestStart, approved)
                    .flatMap(result -> Boolean.TRUE.equals(result.success())
                            ? idempotencyStore.complete(userId, idempotencyKey, result).thenReturn(result)
                            : idempotencyStore.release(userId, idempotencyKey).thenReturn(result))
                    .onErrorResume(error -> idempotencyStore.release(userId, idempotencyKey)
                            .onErrorResume(releaseError -> Mono.empty())
                            .then(Mono.error(error)));
        });
    }

    private Mono<ToolExecutionResult> replayIdempotentResult(String userId, String idempotencyKey,
            long requestStart) {
        return idempotencyStore.find(userId, idempotencyKey)
                .flatMap(found -> Mono.just(found
                        .map(record -> withDuration(record.result() == null
                                ? ToolExecutionResult.failure(
                                        "Duplicate in-flight invocation for idempotency key: " + idempotencyKey)
                                : record.result(), requestStart))
                        .orElseGet(() -> withDuration(ToolExecutionResult.failure(
                                "Duplicate in-flight invocation for idempotency key: " + idempotencyKey),
                                requestStart))));
    }

    private Mono<ToolExecutionResult> evaluateOrExecute(ToolInvocation invocation, String userId,
            ToolDefinition definition, ToolExecutor executor, long requestStart, boolean approved) {
        if (approved) {
            return execute(invocation, userId, definition, executor, requestStart);
        }
        return policyDecision(invocation, definition).flatMap(outcome -> {
            PolicyDecision decision = outcome.decision();
            return switch (decision.decision()) {
                case ALLOW -> execute(invocation, userId, definition, executor, requestStart);
                case DENY -> Mono.just(withDuration(ToolExecutionResult.denied(
                        decision.reason() == null ? "Denied by policy" : decision.reason()), requestStart));
                case REQUIRE_APPROVAL -> suspend(invocation, userId, definition, outcome, requestStart);
            };
        });
    }

    private Mono<ToolExecutionResult> suspend(ToolInvocation invocation, String userId,
            ToolDefinition definition, PolicyOutcome outcome, long requestStart) {
        PolicyDecision decision = outcome.decision();
        String approvalId = decision.approvalId();
        String reason = decision.reason() == null ? "Approval required for tool " + definition.toolId()
                : decision.reason();
        if (approvalId == null || approvalId.isBlank()) {
            // Fail closed: no approval aggregate exists, so the invocation must not proceed.
            return Mono.just(withDuration(ToolExecutionResult.denied(
                    reason + " (approval required but no approval id was produced)"), requestStart));
        }
        suspendedInvocations.put(approvalId, new SuspendedInvocation(approvalId, invocation, definition,
                userId, Instant.now()));
        if (outcome.approvalCreatedHere()) {
            emitApprovalRequired(userId, invocation, approvalId, reason);
        }
        return Mono.just(withDuration(approvalRequiredResult(approvalId, reason, definition.toolId()),
                requestStart));
    }

    private Mono<ToolExecutionResult> execute(ToolInvocation invocation, String userId,
            ToolDefinition definition, ToolExecutor executor, long requestStart) {
        long executionStart = System.nanoTime();
        return executor.execute(invocation.context(), invocation.arguments())
                .subscribeOn(Schedulers.boundedElastic())
                .timeout(properties.getTimeout())
                .map(result -> withDuration(capOutput(result, invocation.toolId()), executionStart))
                .onErrorResume(error -> Mono.just(withDuration(ToolExecutionResult.failure(
                        describe(error)), executionStart)));
    }

    /**
     * Guards the prompt against a single huge tool result. Head + tail is used instead of head-only
     * truncation so errors and conclusions printed at the end of a command are preserved.
     */
    private ToolExecutionResult capOutput(ToolExecutionResult result, String toolId) {
        if (result == null || !(result.output() instanceof String text)) {
            return result;
        }
        int max = Math.max(2000, properties.getMaxOutputChars());
        if (text.length() <= max) {
            return result;
        }
        String capped = ToolResultCompressor.compress(toolId, text, max);
        return new ToolExecutionResult(result.success(), capped, result.error(),
                result.artifactIds(), result.metadata(), result.durationMs());
    }

    private Mono<PolicyOutcome> policyDecision(ToolInvocation invocation, ToolDefinition definition) {
        List<ToolPolicy> available = policies.orderedStream().toList();
        if (available.isEmpty()) {
            if (definition.risk() != null && definition.risk().requiresReview()) {
                return Mono.just(new PolicyOutcome(PolicyDecision.requireApproval(Ids.newId("apr"),
                        "No policy engine configured; " + definition.risk()
                                + " risk tool requires human approval"), true));
            }
            return Mono.just(new PolicyOutcome(PolicyDecision.allow(
                    "No policy engine configured; risk " + definition.risk() + " allowed"), false));
        }
        ToolPolicy policy = available.get(0);
        return Mono.defer(() -> policy.evaluate(invocation, definition))
                .map(decision -> new PolicyOutcome(decision, false))
                .switchIfEmpty(Mono.fromSupplier(() -> new PolicyOutcome(
                        PolicyDecision.deny("Policy engine returned no decision"), false)))
                .onErrorResume(error -> Mono.just(new PolicyOutcome(PolicyDecision.deny(
                        "Policy evaluation failed: " + describe(error)), false)));
    }

    private Mono<ApprovalDecision> resolveDecision(String approvalId, ApprovalDecision requested) {
        if (requested != null) {
            return Mono.just(requested);
        }
        ApprovalService service = approvalService.getIfAvailable();
        if (service == null) {
            return Mono.just(ApprovalDecision.DENY);
        }
        return service.get(approvalId)
                .map(request -> request.decision() == null ? ApprovalDecision.DENY : request.decision())
                .onErrorResume(error -> Mono.just(ApprovalDecision.DENY));
    }

    private static ToolExecutionResult approvalRequiredResult(String approvalId, String reason,
            String toolId) {
        Map<String, Object> metadata = new LinkedHashMap<>();
        metadata.put("approvalId", approvalId);
        metadata.put("requiresApproval", true);
        metadata.put("toolId", toolId);
        metadata.put("reason", reason);
        return new ToolExecutionResult(false, null, "APPROVAL_REQUIRED: " + reason, List.of(),
                metadata, 0);
    }

    private String validateTenant(ToolInvocation invocation) {
        if (invocation == null) {
            throw new InvalidRequestException("Tool invocation is required");
        }
        if (invocation.toolId() == null || invocation.toolId().isBlank()) {
            throw new InvalidRequestException("toolId is required");
        }
        if (invocation.context() == null || invocation.context().userId() == null
                || invocation.context().userId().isBlank()) {
            throw new InvalidRequestException("Tenant (userId) is required for every tool invocation");
        }
        return invocation.context().userId();
    }

    private void audit(String userId, ToolInvocation invocation, ToolExecutionResult result,
            long requestStart) {
        log.info("tool_invocation userId={} toolId={} success={} durationMs={} error={}", userId,
                invocation.toolId(), result.success(), elapsedMillis(requestStart), result.error());
    }

    private void emitStarted(String userId, ToolInvocation invocation) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put(EventPayloadKeys.TOOL_ID, invocation.toolId());
        payload.put("category", "tool");
        emit(PlatformEventType.TOOL_STARTED, userId, invocation, payload);
    }

    private void emitCompleted(String userId, ToolInvocation invocation, ToolExecutionResult result) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put(EventPayloadKeys.TOOL_ID, invocation.toolId());
        payload.put("success", result.success());
        payload.put("durationMs", result.durationMs());
        if (result.error() != null) {
            payload.put(EventPayloadKeys.ERROR, result.error());
        }
        emit(result.success() ? PlatformEventType.TOOL_COMPLETED
                : PlatformEventType.TOOL_FAILED, userId, invocation, payload);
    }

    private void emitApprovalRequired(String userId, ToolInvocation invocation, String approvalId,
            String reason) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put(EventPayloadKeys.TOOL_ID, invocation.toolId());
        payload.put(EventPayloadKeys.APPROVAL_ID, approvalId);
        payload.put(EventPayloadKeys.REASON, reason);
        emit(PlatformEventType.APPROVAL_REQUIRED, userId, invocation, payload);
    }

    private void emitApprovalCompleted(SuspendedInvocation suspended, ApprovalDecision decision) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put(EventPayloadKeys.TOOL_ID, suspended.definition().toolId());
        payload.put(EventPayloadKeys.APPROVAL_ID, suspended.approvalId());
        payload.put(EventPayloadKeys.REASON, decision == null ? "DENY" : decision.name());
        payload.put(ApprovalResumeBridge.SOURCE_KEY, ApprovalResumeBridge.SOURCE_INVOKER);
        emit(PlatformEventType.APPROVAL_COMPLETED, suspended.userId(), suspended.invocation(), payload);
    }

    private void emit(PlatformEventType type, String userId, ToolInvocation invocation,
            Map<String, Object> payload) {
        PlatformEventService service = events.getIfAvailable();
        if (service == null) {
            return;
        }
        String botId = invocation.context() == null ? null : invocation.context().botId();
        String taskId = invocation.context() == null ? null : invocation.context().taskId();
        try {
            service.emit(userId, botId, taskId, null, null, null, type, payload)
                    .subscribeOn(Schedulers.boundedElastic())
                    .subscribe(event -> {
                    }, error -> log.debug("Platform event {} emission failed: {}", type,
                            error.toString()));
        } catch (RuntimeException error) {
            log.debug("Platform event {} emission failed: {}", type, error.toString());
        }
    }

    private static ToolExecutionResult withDuration(ToolExecutionResult result, long startedNanos) {
        if (result == null) {
            return new ToolExecutionResult(false, null, "Tool returned no result", List.of(), Map.of(),
                    elapsedMillis(startedNanos));
        }
        return new ToolExecutionResult(result.success(), result.output(), result.error(),
                result.artifactIds(), result.metadata(), elapsedMillis(startedNanos));
    }

    private static long elapsedMillis(long startedNanos) {
        return Math.max(0L, (System.nanoTime() - startedNanos) / 1_000_000L);
    }

    private static String describe(Throwable error) {
        if (error == null) {
            return "unknown error";
        }
        return error.getMessage() == null || error.getMessage().isBlank()
                ? error.getClass().getSimpleName() : error.getMessage();
    }

    private record PolicyOutcome(PolicyDecision decision, boolean approvalCreatedHere) {
    }

    private record SuspendedInvocation(String approvalId, ToolInvocation invocation,
            ToolDefinition definition, String userId, Instant createdAt) {
    }
}
