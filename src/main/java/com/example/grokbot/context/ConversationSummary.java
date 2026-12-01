package com.example.grokbot.context;

import java.time.Instant;
import java.util.List;

/**
 * Durable rolling summary of one (conversation, bot) pair. Raw chat messages are never deleted;
 * this document only compresses the part of the history that no longer fits the verbatim window.
 */
public record ConversationSummary(
        String summaryId,
        String userId,
        String botId,
        String conversationId,
        String summary,
        List<String> pinnedFacts,
        List<String> openItems,
        List<String> artifactIds,
        String lastMessageId,
        int messageCount,
        Instant from,
        Instant to,
        Instant createdAt,
        Instant updatedAt) {

    public ConversationSummary {
        summary = summary == null ? "" : summary;
        pinnedFacts = pinnedFacts == null ? List.of() : List.copyOf(pinnedFacts);
        openItems = openItems == null ? List.of() : List.copyOf(openItems);
        artifactIds = artifactIds == null ? List.of() : List.copyOf(artifactIds);
    }

    public boolean covers(String messageId) {
        return lastMessageId != null && lastMessageId.equals(messageId);
    }
}
