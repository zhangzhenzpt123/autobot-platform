package com.example.grokbot.knowledge;

import java.time.Instant;

/** One document linked into a knowledge base (bytes and parsed text live on the attachment). */
public record KnowledgeDocument(
        String documentId,
        String knowledgeBaseId,
        String userId,
        String attachmentId,
        String name,
        String kind,
        String summary,
        int chars,
        Instant createdAt) {
}
