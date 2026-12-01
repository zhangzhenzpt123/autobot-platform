package com.example.grokbot.skill.domain;

import java.time.Instant;
import java.util.List;
import java.util.Map;

/** Reusable execution method stored as Markdown + YAML front matter. */
public record SkillDefinition(
        String skillId,
        String name,
        String description,
        String version,
        String instructions,
        List<String> requiredTools,
        Map<String, Object> inputSchema,
        Map<String, Object> outputSchema,
        Map<String, Object> safetyPolicy,
        String source,
        boolean enabled,
        Instant createdAt,
        Instant updatedAt) {

    public SkillDefinition {
        requiredTools = requiredTools == null ? List.of() : List.copyOf(requiredTools);
        inputSchema = inputSchema == null ? Map.of() : Map.copyOf(inputSchema);
        outputSchema = outputSchema == null ? Map.of() : Map.copyOf(outputSchema);
        safetyPolicy = safetyPolicy == null ? Map.of() : Map.copyOf(safetyPolicy);
    }
}
