package com.example.grokbot.interfaces.http.dto;

import com.example.grokbot.bot.domain.BotProfile;
import java.util.List;
import java.util.Map;

/** Partial bot update. Null fields are left unchanged. */
public record UpdateBotRequest(
        String name,
        String role,
        String description,
        String systemPrompt,
        String modelId,
        List<String> skillIds,
        List<String> toolIds,
        Map<String, Object> config) {

    public BotProfile patch() {
        return new BotProfile(null, null, name, role, description, systemPrompt, modelId, null,
                skillIds, toolIds, config, null, null);
    }
}
