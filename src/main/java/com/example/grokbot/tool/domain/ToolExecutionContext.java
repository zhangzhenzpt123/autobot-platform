package com.example.grokbot.tool.domain;

import java.util.Map;

/** Ambient context passed to a tool executor. Credentials are referenced, never inlined. */
public record ToolExecutionContext(
        String userId,
        String botId,
        String taskId,
        String runId,
        String conversationId,
        String sandboxId,
        Map<String, Object> metadata) {

    public ToolExecutionContext {
        metadata = metadata == null ? Map.of() : Map.copyOf(metadata);
    }

    public ToolExecutionContext withSandboxId(String newSandboxId) {
        return new ToolExecutionContext(userId, botId, taskId, runId, conversationId, newSandboxId, metadata);
    }
}
