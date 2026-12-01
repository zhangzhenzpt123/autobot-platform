package com.example.grokbot.event.domain;

import com.example.grokbot.common.enums.PlatformEventType;
import java.time.Instant;
import java.util.Map;

/** Persisted, ordered platform event. SSE clients resume from {@code sequence} via Last-Event-ID. */
public record PlatformEvent(
        String eventId,
        long sequence,
        String userId,
        String botId,
        String taskId,
        String runId,
        String agentId,
        String parentAgentId,
        PlatformEventType eventType,
        Map<String, Object> payload,
        Instant timestamp) {

    public PlatformEvent {
        payload = payload == null ? Map.of() : Map.copyOf(payload);
    }

    public PlatformEvent withSequence(long newSequence) {
        return new PlatformEvent(eventId, newSequence, userId, botId, taskId, runId, agentId,
                parentAgentId, eventType, payload, timestamp);
    }
}
