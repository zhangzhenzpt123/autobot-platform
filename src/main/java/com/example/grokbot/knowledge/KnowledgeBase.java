package com.example.grokbot.knowledge;

import java.time.Instant;

/** A user-owned knowledge base: a named collection of parsed documents used as chat context. */
public record KnowledgeBase(
        String knowledgeBaseId,
        String userId,
        String name,
        String description,
        int documentCount,
        Instant createdAt,
        Instant updatedAt) {
}
