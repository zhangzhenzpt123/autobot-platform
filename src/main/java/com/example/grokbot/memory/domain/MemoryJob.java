package com.example.grokbot.memory.domain;

import java.time.Instant;
import java.util.List;
import java.util.Map;

/** Durable async memory extraction job. */
public record MemoryJob(
        String jobId,
        String userId,
        String botId,
        String conversationId,
        String taskId,
        String goal,
        String result,
        String status,
        int attempts,
        List<String> extractedMemoryIds,
        String error,
        Map<String, Object> metadata,
        Instant createdAt,
        Instant updatedAt) {

    public MemoryJob {
        extractedMemoryIds = extractedMemoryIds == null ? List.of() : List.copyOf(extractedMemoryIds);
        metadata = metadata == null ? Map.of() : Map.copyOf(metadata);
    }
}
