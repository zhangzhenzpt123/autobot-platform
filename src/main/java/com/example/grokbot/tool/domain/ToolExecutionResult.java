package com.example.grokbot.tool.domain;

import java.util.List;
import java.util.Map;

/** Result of a tool invocation. */
public record ToolExecutionResult(
        boolean success,
        Object output,
        String error,
        List<String> artifactIds,
        Map<String, Object> metadata,
        long durationMs) {

    public ToolExecutionResult {
        artifactIds = artifactIds == null ? List.of() : List.copyOf(artifactIds);
        metadata = metadata == null ? Map.of() : Map.copyOf(metadata);
    }

    public static ToolExecutionResult success(Object output) {
        return new ToolExecutionResult(true, output, null, List.of(), Map.of(), 0);
    }

    public static ToolExecutionResult success(Object output, Map<String, Object> metadata) {
        return new ToolExecutionResult(true, output, null, List.of(), metadata, 0);
    }

    public static ToolExecutionResult failure(String error) {
        return new ToolExecutionResult(false, null, error, List.of(), Map.of(), 0);
    }

    public static ToolExecutionResult denied(String reason) {
        return new ToolExecutionResult(false, null, "DENIED: " + reason, List.of(),
                Map.of("denied", true), 0);
    }
}
