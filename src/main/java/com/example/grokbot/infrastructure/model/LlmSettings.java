package com.example.grokbot.infrastructure.model;

import com.example.grokbot.common.util.Texts;
import com.example.grokbot.infrastructure.config.AutoBotProperties;
import java.util.Locale;

/** Effective LLM settings (configuration file defaults, optionally overridden from the web UI). */
public record LlmSettings(
        String provider,
        String baseUrl,
        String model,
        String apiKey,
        double temperature,
        int maxTokens,
        String reasoningEffort,
        String source) {

    public static final String SOURCE_FILE = "file";
    public static final String SOURCE_WEB = "web";

    public static LlmSettings from(AutoBotProperties.Llm llm, String source) {
        return new LlmSettings(
                normalizeProvider(llm.getProvider()),
                Texts.isBlank(llm.getBaseUrl()) ? "https://api.deepseek.com" : llm.getBaseUrl().strip(),
                Texts.isBlank(llm.getModel()) ? "deepseek-chat" : llm.getModel().strip(),
                llm.getApiKey() == null ? "" : llm.getApiKey().strip(),
                llm.getTemperature(),
                llm.getMaxTokens(),
                Texts.isBlank(llm.getReasoningEffort()) ? "high" : llm.getReasoningEffort().strip(),
                source == null ? SOURCE_FILE : source);
    }

    public static String normalizeProvider(String raw) {
        String provider = raw == null ? "" : raw.trim().toLowerCase(Locale.ROOT);
        return provider.isBlank() ? "deterministic" : provider;
    }

    public boolean deterministic() {
        return "deterministic".equals(normalizeProvider(provider));
    }

    public boolean realConfigured() {
        return !deterministic() && !Texts.isBlank(apiKey);
    }

    public AutoBotProperties.Llm toLlm() {
        AutoBotProperties.Llm llm = new AutoBotProperties.Llm();
        llm.setProvider(provider);
        llm.setBaseUrl(baseUrl);
        llm.setModel(model);
        llm.setApiKey(apiKey);
        llm.setTemperature(temperature);
        llm.setMaxTokens(maxTokens);
        llm.setReasoningEffort(reasoningEffort);
        return llm;
    }
}
