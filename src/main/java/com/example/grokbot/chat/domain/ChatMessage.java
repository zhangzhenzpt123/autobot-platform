package com.example.grokbot.chat.domain;

import com.example.grokbot.common.enums.MessageRole;
import java.time.Instant;
import java.util.Map;

/** A single message inside a conversation. */
public record ChatMessage(
        String messageId,
        String conversationId,
        String userId,
        String botId,
        String taskId,
        MessageRole role,
        String content,
        Map<String, Object> metadata,
        Instant createdAt) {

    public ChatMessage {
        metadata = metadata == null ? Map.of() : Map.copyOf(metadata);
    }
}
