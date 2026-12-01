package com.example.grokbot.agent.domain;

import java.time.Instant;
import java.util.List;
import java.util.Map;

/** A materialised agent identity (long lived in storage, runtime instances are rebuilt per run). */
public record AgentDefinition(
        String agentId,
        String userId,
        String botId,
        String name,
        String role,
        String systemPrompt,
        List<String> skillIds,
        List<String> toolIds,
        String modelId,
        Map<String, Object> config,
        Instant createdAt,
        Instant updatedAt) {

    public AgentDefinition {
        skillIds = skillIds == null ? List.of() : List.copyOf(skillIds);
        toolIds = toolIds == null ? List.of() : List.copyOf(toolIds);
        config = config == null ? Map.of() : Map.copyOf(config);
    }
}
