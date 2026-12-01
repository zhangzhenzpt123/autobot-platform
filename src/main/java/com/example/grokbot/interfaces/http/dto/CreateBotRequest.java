package com.example.grokbot.interfaces.http.dto;

import java.util.List;
import java.util.Map;

/** HTTP request to create a bot. */
public record CreateBotRequest(
        String name,
        String role,
        String description,
        String systemPrompt,
        String modelId,
        List<String> skillIds,
        List<String> toolIds,
        Map<String, Object> config) {

    public com.example.grokbot.bot.domain.CreateBotCommand toCommand() {
        return new com.example.grokbot.bot.domain.CreateBotCommand(name, role, description,
                systemPrompt, modelId, skillIds, toolIds, config);
    }
}
