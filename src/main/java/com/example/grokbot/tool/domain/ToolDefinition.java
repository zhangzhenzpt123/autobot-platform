package com.example.grokbot.tool.domain;

import com.example.grokbot.common.enums.RiskLevel;
import java.time.Instant;
import java.util.List;
import java.util.Map;

/** Registered tool metadata. Every invocation goes through the policy engine. */
public record ToolDefinition(
        String toolId,
        String name,
        String description,
        ToolCategory category,
        RiskLevel risk,
        Map<String, Object> inputSchema,
        Map<String, Object> outputSchema,
        List<String> requiredScopes,
        boolean enabled,
        Map<String, Object> config,
        Instant createdAt,
        Instant updatedAt) {

    public ToolDefinition {
        inputSchema = inputSchema == null ? Map.of() : Map.copyOf(inputSchema);
        outputSchema = outputSchema == null ? Map.of() : Map.copyOf(outputSchema);
        requiredScopes = requiredScopes == null ? List.of() : List.copyOf(requiredScopes);
        config = config == null ? Map.of() : Map.copyOf(config);
        risk = risk == null ? RiskLevel.MEDIUM : risk;
    }
}
