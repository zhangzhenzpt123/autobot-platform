package com.example.grokbot.infrastructure.model.agentscope;

import com.example.grokbot.common.util.Texts;
import com.example.grokbot.infrastructure.config.AutoBotProperties;
import com.example.grokbot.infrastructure.model.LlmSettingsService;
import io.agentscope.core.model.Model;
import io.agentscope.extensions.model.openai.OpenAIChatModel;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * Builds the AgentScope model client for a run.
 *
 * <p>When {@code grokbot.llm.provider=deterministic} (the default) or no API key is configured
 * this factory returns empty and the runtime keeps its in-package deterministic
 * {@code io.agentscope.core.model.Model}. When an OpenAI compatible key is present it returns a real
 * {@link OpenAIChatModel}; construction failures are contained (the deterministic model is used
 * instead) so an invalid key never breaks the event loop.
 */
@Component
public class AgentScopeModelFactory {

    private static final Logger log = LoggerFactory.getLogger(AgentScopeModelFactory.class);

    private final LlmSettingsService settings;

    public AgentScopeModelFactory(LlmSettingsService settings) {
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

    /**
     * Creates a real AgentScope OpenAI model.
     *
     * @return the model, or empty when the deterministic path must be used
     */
    public Optional<Model> create(String agentModelId) {
        return create(agentModelId, null);
    }

    /**
     * Creates a real AgentScope OpenAI model with an optional per-request reasoning level. The
     * level is resolved from the request first, then {@code grokbot.llm.reasoning-effort}.
     */
    public Optional<Model> create(String agentModelId, String reasoningEffort) {
        if (!realModelConfigured()) {
            return Optional.empty();
        }
        try {
            AutoBotProperties.Llm llm = settings.effectiveLlm(resolvedModelId(agentModelId));
            com.example.grokbot.common.enums.ReasoningEffort effort =
                    com.example.grokbot.common.enums.ReasoningEffort.from(
                            Texts.isBlank(reasoningEffort) ? llm.getReasoningEffort()
                                    : reasoningEffort);
            OpenAIChatModel.Builder builder = OpenAIChatModel.builder()
                    .apiKey(llm.getApiKey())
                    .modelName(llm.getModel())
                    .generateOptions(io.agentscope.core.model.GenerateOptions.builder()
                            .reasoningEffort(effort.wire(llm.getProvider()))
                            .build())
                    .stream(true);
            if (!Texts.isBlank(llm.getBaseUrl())) {
                builder.baseUrl(llm.getBaseUrl());
            }
            return Optional.of(builder.build());
        } catch (Throwable error) {
            log.warn("Unable to build the AgentScope OpenAI model, falling back to deterministic: {}",
                    error.toString());
            return Optional.empty();
        }
    }
}