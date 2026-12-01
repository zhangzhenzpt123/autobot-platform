package com.example.grokbot.tool.executor;

import com.example.grokbot.common.enums.RiskLevel;
import com.example.grokbot.tool.domain.ToolCategory;
import com.example.grokbot.tool.domain.ToolDefinition;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Small factory that keeps built-in tool metadata (schemas, risk, scopes) consistent. */
public final class ToolDefinitions {

    private ToolDefinitions() {
    }

    public static ToolDefinition of(String toolId, String name, String description, ToolCategory category,
            RiskLevel risk, Map<String, Object> properties, List<String> required, Map<String, Object> config) {
        Map<String, Object> schema = new LinkedHashMap<>();
        schema.put("type", "object");
        schema.put("properties", properties == null ? Map.of() : properties);
        schema.put("required", required == null ? List.of() : required);
        Instant now = Instant.now();
        return new ToolDefinition(toolId, name, description, category, risk, schema, Map.of(),
                List.of("tools:execute"), true, config == null ? Map.of() : config, now, now);
    }

    public static Map<String, Object> property(String type, String description) {
        Map<String, Object> property = new LinkedHashMap<>();
        property.put("type", type);
        property.put("description", description);
        return property;
    }

    public static Map<String, Object> property(String type, String description, Object defaultValue) {
        Map<String, Object> property = property(type, description);
        property.put("default", defaultValue);
        return property;
    }
}
