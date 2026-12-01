package com.example.grokbot.chat.domain;

import java.time.Instant;
import java.util.List;
import java.util.Map;

/** A chat is an interaction surface; it never owns memory. */
public record Conversation(
        String conversationId,
        String userId,
        String botId,
        String title,
        ConversationType type,
        List<String> participantBotIds,
        Map<String, Object> metadata,
        Instant createdAt,
        Instant updatedAt) {

    public Conversation {
        participantBotIds = participantBotIds == null ? List.of() : List.copyOf(participantBotIds);
        metadata = metadata == null ? Map.of() : Map.copyOf(metadata);
        type = type == null ? ConversationType.DIRECT : type;
    }
}
