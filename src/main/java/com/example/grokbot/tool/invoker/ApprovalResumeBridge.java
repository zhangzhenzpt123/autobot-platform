package com.example.grokbot.tool.invoker;

import com.example.grokbot.common.enums.ApprovalDecision;
import com.example.grokbot.common.enums.PlatformEventType;
import com.example.grokbot.event.EventPayloadKeys;
import com.example.grokbot.event.domain.PlatformEvent;
import com.example.grokbot.tool.ToolInvoker;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import reactor.core.scheduler.Schedulers;

/**
 * Bridge between the approval center and the tool runtime.
 *
 * <p>When a human (or an approved policy) resolves a suspended tool invocation, the approval module
 * publishes {@code APPROVAL_COMPLETED}. This listener resumes the suspended invocation so an
 * {@code ALLOW_ONCE} / {@code ALLOW_ALWAYS} decision actually executes the tool exactly once.
 * Events produced by the invoker itself are marked with {@code source=tool-invoker} and ignored to
 * avoid a resume loop.
 *
 * <p>The suspended invocation map is in-process: a decision handled by a different pod cannot
 * resume it (best effort, same as run cancellation). Durable external side effects are additionally
 * protected by the invocation idempotency key.
 */
@Component
public class ApprovalResumeBridge {

    static final String SOURCE_KEY = "source";
    static final String SOURCE_INVOKER = "tool-invoker";

    private static final Logger log = LoggerFactory.getLogger(ApprovalResumeBridge.class);

    private final ToolInvoker invoker;

    public ApprovalResumeBridge(ToolInvoker invoker) {
        this.invoker = invoker;
    }

    @EventListener
    public void onPlatformEvent(PlatformEvent event) {
        if (event.eventType() != PlatformEventType.APPROVAL_COMPLETED) {
            return;
        }
        Map<String, Object> payload = event.payload();
        if (SOURCE_INVOKER.equals(String.valueOf(payload.get(SOURCE_KEY)))) {
            return;
        }
        String approvalId = asString(payload.get(EventPayloadKeys.APPROVAL_ID));
        if (approvalId == null || approvalId.isBlank()) {
            return;
        }
        ApprovalDecision decision = parseDecision(
                asString(payload.getOrDefault("decision", payload.get(EventPayloadKeys.REASON))));
        if (decision == null) {
            return;
        }
        invoker.resume(approvalId, decision)
                .subscribeOn(Schedulers.boundedElastic())
                .subscribe(result -> {
                    if (!result.success() && result.error() != null) {
                        log.info("Resumed tool invocation {} for approval {}: {}", approvalId,
                                approvalId, result.error());
                    }
                }, error -> log.warn("Unable to resume suspended invocation for approval {}: {}",
                        approvalId, error.toString()));
    }

    private ApprovalDecision parseDecision(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            return ApprovalDecision.valueOf(raw.trim().toUpperCase());
        } catch (IllegalArgumentException ignored) {
            return null;
        }
    }

    private String asString(Object value) {
        return value == null ? null : String.valueOf(value);
    }
}
