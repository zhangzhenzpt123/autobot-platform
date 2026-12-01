package com.example.grokbot.bot.domain;

import com.example.grokbot.common.enums.BotStatus;
import java.time.Instant;
import java.util.List;
import java.util.Map;

/**
 * Durable bot identity: the central aggregate of the platform (Bot, not Chat, owns memory,
 * runtime, tools, skills, chats, tasks and artifacts).
 */
public record BotProfile(
        String botId,
        String userId,
        String name,
        String role,
        String description,
        String systemPrompt,
        String modelId,
        BotStatus status,
        List<String> skillIds,
        List<String> toolIds,
        Map<String, Object> config,
        Instant createdAt,
        Instant updatedAt) {

    public BotProfile {
        skillIds = skillIds == null ? List.of() : List.copyOf(skillIds);
        toolIds = toolIds == null ? List.of() : List.copyOf(toolIds);
        config = config == null ? Map.of() : Map.copyOf(config);
        status = status == null ? BotStatus.ACTIVE : status;
    }

    public BotProfile withStatus(BotStatus newStatus, Instant now) {
        return new BotProfile(botId, userId, name, role, description, systemPrompt, modelId,
                newStatus, skillIds, toolIds, config, createdAt, now);
    }

    public BotProfile updated(BotProfile patch, Instant now) {
        return new BotProfile(
                botId,
                userId,
                patch.name() != null ? patch.name() : name,
                patch.role() != null ? patch.role() : role,
                patch.description() != null ? patch.description() : description,
                patch.systemPrompt() != null ? patch.systemPrompt() : systemPrompt,
                patch.modelId() != null ? patch.modelId() : modelId,
                patch.status() != null ? patch.status() : status,
                patch.skillIds() != null ? patch.skillIds() : skillIds,
                patch.toolIds() != null ? patch.toolIds() : toolIds,
                patch.config() != null ? patch.config() : config,
                createdAt,
                now);
    }
}
