package com.example.grokbot.tool.custom;

import com.example.grokbot.common.enums.RiskLevel;
import java.util.List;
import java.util.Map;

/**
 * A user-defined HTTP tool. Installed from the console/API, persisted to disk and registered into
 * the regular tool catalog, so PolicyEngine, approvals and audit apply exactly as for built-in
 * tools. URL/header/body templates support {@code {{argument}}} placeholders.
 */
public record CustomToolDefinition(
        String id,
        String toolId,
        String name,
        String description,
        String method,
        String url,
        Map<String, String> headers,
        String bodyTemplate,
        Map<String, Object> inputSchema,
        RiskLevel risk,
        boolean enabled,
        String createdAt,
        String updatedAt) {

    public CustomToolDefinition {
        headers = headers == null ? Map.of() : Map.copyOf(headers);
        inputSchema = inputSchema == null ? Map.of() : Map.copyOf(inputSchema);
        method = method == null || method.isBlank() ? "GET" : method.toUpperCase(java.util.Locale.ROOT);
        risk = risk == null ? RiskLevel.HIGH : risk;
    }
}
