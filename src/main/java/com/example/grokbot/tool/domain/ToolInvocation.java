package com.example.grokbot.tool.domain;

import java.util.Map;

/** A single tool invocation request. */
public record ToolInvocation(
        String toolId,
        Map<String, Object> arguments,
        ToolExecutionContext context,
        String idempotencyKey) {

    public ToolInvocation {
        arguments = arguments == null ? Map.of() : Map.copyOf(arguments);
    }

    public static ToolInvocation of(String toolId, Map<String, Object> arguments, ToolExecutionContext context) {
        return new ToolInvocation(toolId, arguments, context, null);
    }
}
