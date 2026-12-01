package com.example.grokbot.infrastructure.model;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.example.grokbot.agent.runtime.LlmGateway;
import com.example.grokbot.common.error.InvalidRequestException;
import com.example.grokbot.infrastructure.config.AutoBotProperties;
import org.junit.jupiter.api.Test;

class ModelConfigurationTest {

    @Test
    void propertiesDefaultToDeepSeek() {
        AutoBotProperties.Llm llm = new AutoBotProperties().getLlm();
        assertThat(llm.getProvider()).isEqualTo("deepseek");
        assertThat(llm.getBaseUrl()).isEqualTo("https://api.deepseek.com");
        assertThat(llm.getModel()).isEqualTo("deepseek-chat");
        assertThat(llm.getApiKey()).isEmpty();
    }

    @Test
    void fallsBackToDeterministicWithoutApiKey() {
        AutoBotProperties properties = new AutoBotProperties();
        LlmSettingsService service = new LlmSettingsService(properties);
        assertThat(service.gateway()).isInstanceOf(DeterministicLlmGateway.class);
        assertThat(service.gateway().provider()).isEqualTo("deterministic");
        assertThat(service.view().source()).isEqualTo(LlmSettings.SOURCE_FILE);
        assertThat(service.view().realModelActive()).isFalse();
    }

    @Test
    void buildsSpringAiGatewayWhenDeepSeekKeyIsPresent() {
        AutoBotProperties properties = new AutoBotProperties();
        properties.getLlm().setApiKey("sk-test-deepseek");
        LlmSettingsService service = new LlmSettingsService(properties);
        assertThat(service.gateway()).isInstanceOf(SpringAiLlmGateway.class);
        assertThat(service.gateway().provider()).isEqualTo("spring-ai");
        assertThat(service.realModelConfigured()).isTrue();
    }

    @Test
    void appliesReasoningEffortToDeepSeekOptions() {
        AutoBotProperties.Llm llm = new AutoBotProperties.Llm();
        llm.setApiKey("sk-test");
        llm.setReasoningEffort("max");

        var model = ModelConfiguration.deepSeekChatModel(llm);
        var options = (org.springframework.ai.deepseek.DeepSeekChatOptions) model
                .getDefaultOptions();

        assertThat(options.getReasoningEffort()).isEqualTo(
                org.springframework.ai.deepseek.api.DeepSeekApi.ChatCompletionRequest
                        .ReasoningEffort.MAX);
    }

    @Test
    void deterministicProviderNeverBuildsRemoteModel() {
        AutoBotProperties properties = new AutoBotProperties();
        properties.getLlm().setProvider("deterministic");
        properties.getLlm().setApiKey("sk-test");
        LlmSettingsService service = new LlmSettingsService(properties);
        assertThat(service.gateway()).isInstanceOf(DeterministicLlmGateway.class);
    }

    @Test
    void webUpdateOverridesDefaultsAndMasksApiKey() {
        AutoBotProperties properties = new AutoBotProperties();
        properties.getLlm().setApiKey("sk-file-key");
        LlmSettingsService service = new LlmSettingsService(properties);

        LlmSettingsView view = service.update(new LlmSettingsCommand("deterministic",
                "https://api.deepseek.com", "deepseek-chat", "sk-web-secret-1234",
                0.5, 1024)).block();
        assertThat(view).isNotNull();
        assertThat(view.source()).isEqualTo(LlmSettings.SOURCE_WEB);
        assertThat(view.provider()).isEqualTo("deterministic");
        assertThat(view.apiKeyConfigured()).isTrue();
        assertThat(view.apiKeyMasked()).isEqualTo("••••1234").doesNotContain("sk-web-secret");
        assertThat(service.gateway()).isInstanceOf(DeterministicLlmGateway.class);

        LlmSettingsView reset = service.reset().block();
        assertThat(reset).isNotNull();
        assertThat(reset.source()).isEqualTo(LlmSettings.SOURCE_FILE);
        assertThat(reset.provider()).isEqualTo("deepseek");
    }

    @Test
    void blankApiKeyKeepsExistingKey() {
        AutoBotProperties properties = new AutoBotProperties();
        properties.getLlm().setApiKey("sk-file-key");
        LlmSettingsService service = new LlmSettingsService(properties);
        LlmSettingsView view = service.update(new LlmSettingsCommand("deepseek",
                null, "deepseek-flash", "", null, null)).block();
        assertThat(view.apiKeyConfigured()).isTrue();
        assertThat(service.current().apiKey()).isEqualTo("sk-file-key");
        assertThat(service.current().model()).isEqualTo("deepseek-flash");
    }

    @Test
    void rejectsUnknownProviderAndInvalidBaseUrl() {
        LlmSettingsService service = new LlmSettingsService(new AutoBotProperties());
        assertThatThrownBy(() -> service.update(new LlmSettingsCommand("unknown",
                null, null, null, null, null)).block())
                .isInstanceOf(InvalidRequestException.class);
        assertThatThrownBy(() -> service.update(new LlmSettingsCommand("deepseek",
                "not-a-url", null, "sk-test", null, null)).block())
                .isInstanceOf(InvalidRequestException.class);
    }
}
