package com.example.grokbot.infrastructure.model.springai;

import com.example.grokbot.common.util.Texts;
import com.example.grokbot.infrastructure.config.AutoBotProperties;
import com.example.grokbot.infrastructure.model.LlmSettingsService;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import com.example.grokbot.infrastructure.model.ModelConfiguration;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.stereotype.Component;

/**
 * Builds the Spring AI chat model used by the Spring AI runtime adapter.
 *
 * <p>When {@code grokbot.llm.provider=deterministic} (the default) or no API key is configured no
 * real model is created and the runtime keeps its in-package deterministic {@link ChatModel}. When
 * an OpenAI compatible key is present a real {@link OpenAiChatModel} is built; construction errors
 * are contained so an offline/misconfigured environment always degrades to the deterministic model
 * instead of failing the run.
 */
@Component
public class SpringAiModelFactory {

    private static final Logger log = LoggerFactory.getLogger(SpringAiModelFactory.class);

    private final LlmSettingsService settings;

    public SpringAiModelFactory(LlmSettingsService settings) {
        this.settings = settings;
    }

    /** True when a real OpenAI compatible model should be used. */
    public boolean realModelConfigured() {
        return settings.realModelConfigured();
    }

    /** Configured model id, falling back to the per-agent id and then the global default. */
    public String resolvedModelId(String agentModelId) {
        if (!Texts.isBlank(agentModelId)) {
            return agentModelId;
        }
        return settings.current().model();
    }

    /** @return the real Spring AI chat model, or empty when the deterministic path must be used. */
    public Optional<ChatModel> create(String agentModelId) {
        return create(agentModelId, null);
    }

    /**
     * Creates a real Spring AI chat model with an optional per-request reasoning level. The level
     * is resolved from the request first, then {@code grokbot.llm.reasoning-effort}.
     */
    public Optional<ChatModel> create(String agentModelId, String reasoningEffort) {
        if (!realModelConfigured()) {
            return Optional.empty();
        }
        try {
            AutoBotProperties.Llm llm = settings.effectiveLlm(resolvedModelId(agentModelId));
            if (!Texts.isBlank(reasoningEffort)) {
                llm.setReasoningEffort(
                        com.example.grokbot.common.enums.ReasoningEffort.from(reasoningEffort).id());
            }
            var chatModel = ModelConfiguration.deepSeekChatModel(llm);
            return Optional.of(chatModel);
        } catch (Throwable error) {
            log.warn("Unable to build the Spring AI OpenAI model, falling back to deterministic: {}",
                    error.toString());
            return Optional.empty();
        }
    }
}