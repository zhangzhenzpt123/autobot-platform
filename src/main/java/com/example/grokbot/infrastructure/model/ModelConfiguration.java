package com.example.grokbot.infrastructure.model;

import com.example.grokbot.agent.runtime.LlmGateway;
import com.example.grokbot.infrastructure.config.AutoBotProperties;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.deepseek.DeepSeekChatModel;
import org.springframework.ai.deepseek.DeepSeekChatOptions;
import org.springframework.ai.deepseek.api.DeepSeekApi;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Wires the platform LLM gateway. The concrete client is resolved dynamically from
 * {@link LlmSettingsService}, whose defaults come from the configuration file and can be
 * overridden from the web console without restarting the application.
 */
@Configuration
public class ModelConfiguration {

    @Bean
    public LlmGateway llmGateway(LlmSettingsService settings) {
        return new DynamicLlmGateway(settings);
    }

    /** Builds the Spring AI DeepSeek chat model from the platform LLM settings. */
    public static ChatModel deepSeekChatModel(AutoBotProperties.Llm llm) {
        DeepSeekApi api = DeepSeekApi.builder()
                .apiKey(llm.getApiKey())
                .baseUrl(llm.getBaseUrl())
                .build();
        var optionsBuilder = DeepSeekChatOptions.builder()
                .model(llm.getModel())
                .temperature(llm.getTemperature())
                .maxTokens(llm.getMaxTokens());
        if (com.example.grokbot.common.enums.ReasoningEffort.from(llm.getReasoningEffort())
                == com.example.grokbot.common.enums.ReasoningEffort.MAX) {
            optionsBuilder.reasoningEffortMax();
        } else {
            optionsBuilder.reasoningEffortHigh();
        }
        DeepSeekChatOptions options = optionsBuilder.build();
        return DeepSeekChatModel.builder()
                .deepSeekApi(api)
                .options(options)
                .build();
    }
}
