package com.example.grokbot.agent.domain;

import java.time.Instant;
import java.util.Map;

/** Inter-agent message envelope. Agents never call each other through in-memory objects. */
public record AgentMessage(
        String messageId,
        String conversationId,
        String fromAgentId,
        String toAgentId,
        String taskId,
        String messageType,
        String content,
        Map<String, Object> metadata,
        Instant createdAt) {

    public AgentMessage {
        metadata = metadata == null ? Map.of() : Map.copyOf(metadata);
    }
}
