package com.example.grokbot.memory.domain;

import com.example.grokbot.common.enums.MemoryLayer;
import com.example.grokbot.common.enums.MemoryType;
import java.time.Instant;
import java.util.List;
import java.util.Map;

/** A durable memory item, scoped to (user, bot, project) so bots never share memories by default. */
public record AgentMemory(
        String memoryId,
        String userId,
        String botId,
        String projectId,
        String conversationId,
        String taskId,
        MemoryType type,
        MemoryLayer layer,
        String content,
        String summary,
        Map<String, Object> metadata,
        List<String> tags,
        double importance,
        int accessCount,
        Instant lastAccessedAt,
        Instant createdAt,
        Instant updatedAt) {

    public AgentMemory {
        metadata = metadata == null ? Map.of() : Map.copyOf(metadata);
        tags = tags == null ? List.of() : List.copyOf(tags);
        layer = layer == null ? MemoryLayer.SEMANTIC : layer;
        type = type == null ? MemoryType.FACT : type;
    }
}
