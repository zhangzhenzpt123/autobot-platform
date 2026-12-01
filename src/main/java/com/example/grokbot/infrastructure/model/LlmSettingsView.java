package com.example.grokbot.infrastructure.model;

import java.util.List;

/** Safe view of the effective LLM settings: the raw API key is never returned. */
public record LlmSettingsView(
        String provider,
        String baseUrl,
        String model,
        boolean apiKeyConfigured,
        String apiKeyMasked,
        double temperature,
        int maxTokens,
        String source,
        String activeGateway,
        boolean realModelActive,
        List<String> providers,
        String note) {
}
