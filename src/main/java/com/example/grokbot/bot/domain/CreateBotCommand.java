package com.example.grokbot.bot.domain;

import java.util.List;
import java.util.Map;

/** Command used to create a durable bot. */
public record CreateBotCommand(
        String name,
        String role,
        String description,
        String systemPrompt,
        String modelId,
        List<String> skillIds,
        List<String> toolIds,
        Map<String, Object> config) {
}
