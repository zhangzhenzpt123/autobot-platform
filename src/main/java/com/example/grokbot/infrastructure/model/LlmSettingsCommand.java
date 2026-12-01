package com.example.grokbot.infrastructure.model;

/** Web/API command to change the effective LLM settings. Blank API key keeps the existing key. */
public record LlmSettingsCommand(
        String provider,
        String baseUrl,
        String model,
        String apiKey,
        Double temperature,
        Integer maxTokens) {
}
