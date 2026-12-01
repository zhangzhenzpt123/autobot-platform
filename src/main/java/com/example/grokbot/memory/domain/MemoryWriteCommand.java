package com.example.grokbot.memory.domain;

import com.example.grokbot.common.enums.MemoryLayer;
import com.example.grokbot.common.enums.MemoryType;
import java.util.List;
import java.util.Map;

/** Command to persist a memory item. Writes are asynchronous to the agent main path. */
public record MemoryWriteCommand(
        String userId,
        String botId,
        String projectId,
        String conversationId,
        String taskId,
        MemoryType type,
        MemoryLayer layer,
        String content,
        String summary,
        List<String> tags,
        Map<String, Object> metadata,
        double importance,
        String source) {

    public MemoryWriteCommand {
        tags = tags == null ? List.of() : List.copyOf(tags);
        metadata = metadata == null ? Map.of() : Map.copyOf(metadata);
        layer = layer == null ? MemoryLayer.SEMANTIC : layer;
        type = type == null ? MemoryType.FACT : type;
        importance = importance <= 0 ? 0.5 : Math.min(1.0, importance);
    }

    public static MemoryWriteCommand episode(String userId, String botId, String conversationId,
            String taskId, String content, double importance) {
        return new MemoryWriteCommand(userId, botId, null, conversationId, taskId,
                MemoryType.EPISODE, MemoryLayer.EPISODIC, content, null, List.of("episode"),
                Map.of("taskId", taskId == null ? "" : taskId), importance, "task-runtime");
    }
}
