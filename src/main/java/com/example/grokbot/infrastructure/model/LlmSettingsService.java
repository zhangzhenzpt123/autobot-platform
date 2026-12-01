package com.example.grokbot.infrastructure.model;

import com.example.grokbot.agent.runtime.LlmGateway;
import com.example.grokbot.common.error.InvalidRequestException;
import com.example.grokbot.common.util.Texts;
import com.example.grokbot.infrastructure.config.AutoBotProperties;
import com.example.grokbot.usage.TokenUsageRecorder;
import java.net.URI;
import java.util.List;
import java.util.Locale;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Mono;

/**
 * Holds the effective LLM configuration: the {@code grokbot.llm.*} configuration file values by
 * default, optionally overridden at runtime through the web console/API. The active gateway is
 * rebuilt on change and used dynamically by the platform, the AgentScope adapter and the Spring AI
 * adapter without a restart.
 */
@Service
public class LlmSettingsService {

    private static final Logger log = LoggerFactory.getLogger(LlmSettingsService.class);

    private static final List<String> PROVIDERS = List.of("deepseek", "spring-ai", "deterministic");

    private final AutoBotProperties properties;

    private volatile LlmSettings settings;
    private volatile LlmGateway gateway;
    private TokenUsageRecorder usageRecorder;

    public LlmSettingsService(AutoBotProperties properties) {
        this.properties = properties;
        this.settings = LlmSettings.from(properties.getLlm(), LlmSettings.SOURCE_FILE);
        this.gateway = buildGateway(settings);
        log.info("LLM settings loaded from configuration: provider={} baseUrl={} model={} "
                        + "apiKeyConfigured={} gateway={}",
                settings.provider(), settings.baseUrl(), settings.model(),
                !Texts.isBlank(settings.apiKey()), gateway.provider());
        if ("deterministic".equals(gateway.provider())) {
            log.warn("LLM: deterministic fallback active. Generated text is an offline "
                    + "placeholder, not a real model answer. Configure GROKBOT_LLM_API_KEY "
                    + "(or grokbot.llm.api-key) and restart for real generation.");
        }
    }

    /**
     * Attaches the token recorder to the live gateway and to every gateway rebuilt later. Optional
     * so unit tests can build the service with a single constructor argument.
     */
    @Autowired(required = false)
    public void setUsageRecorder(TokenUsageRecorder usageRecorder) {
        this.usageRecorder = usageRecorder;
        attachUsageRecorder(this.gateway);
    }

    private LlmGateway attachUsageRecorder(LlmGateway candidate) {
        if (candidate instanceof SpringAiLlmGateway springAi) {
            springAi.setUsageRecorder(usageRecorder);
        } else if (candidate instanceof DeterministicLlmGateway deterministic) {
            deterministic.setUsageRecorder(usageRecorder);
        }
        return candidate;
    }

    public LlmSettings current() {
        return settings;
    }

    public LlmGateway gateway() {
        return gateway;
    }

    public boolean realModelConfigured() {
        return settings.realConfigured() && gateway != null && !"deterministic".equals(gateway.provider());
    }

    public String resolvedModelId(String agentModelId) {
        return Texts.isBlank(agentModelId) ? settings.model() : agentModelId.strip();
    }

    /** Effective LLM options for one agent run (optionally overriding the model id). */
    public AutoBotProperties.Llm effectiveLlm(String agentModelId) {
        AutoBotProperties.Llm llm = settings.toLlm();
        if (!Texts.isBlank(agentModelId)) {
            llm.setModel(agentModelId.strip());
        }
        return llm;
    }

    public LlmSettingsView view() {
        LlmSettings current = settings;
        LlmGateway active = gateway;
        boolean configured = !Texts.isBlank(current.apiKey());
        return new LlmSettingsView(
                current.provider(),
                current.baseUrl(),
                current.model(),
                configured,
                configured ? mask(current.apiKey()) : "",
                current.temperature(),
                current.maxTokens(),
                current.source(),
                active == null ? "deterministic" : active.provider(),
                active != null && !"deterministic".equals(active.provider()),
                PROVIDERS,
                LlmSettings.SOURCE_WEB.equals(current.source())
                        ? "当前使用网页保存的运行时配置；重置可恢复 application.yml 默认值。"
                        : "当前使用配置文件（application.yml / 环境变量）默认值；网页修改即时生效。");
    }

    public synchronized Mono<LlmSettingsView> update(LlmSettingsCommand command) {
        return Mono.fromSupplier(() -> {
            if (command == null) {
                throw new InvalidRequestException("LLM settings command is required");
            }
            LlmSettings base = settings;
            String provider = LlmSettings.normalizeProvider(
                    Texts.isBlank(command.provider()) ? base.provider() : command.provider());
            if (!PROVIDERS.contains(provider)) {
                throw new InvalidRequestException("Unsupported LLM provider: " + provider
                        + " (supported: " + String.join(", ", PROVIDERS) + ")");
            }
            String baseUrl = Texts.isBlank(command.baseUrl()) ? base.baseUrl()
                    : command.baseUrl().strip();
            String model = Texts.isBlank(command.model()) ? base.model() : command.model().strip();
            String apiKey = Texts.isBlank(command.apiKey()) ? base.apiKey()
                    : command.apiKey().strip();
            double temperature = command.temperature() == null
                    ? base.temperature() : command.temperature();
            int maxTokens = command.maxTokens() == null
                    ? base.maxTokens() : command.maxTokens();
            if (!"deterministic".equals(provider)) {
                validateBaseUrl(baseUrl);
            }
            if (temperature < 0.0 || temperature > 2.0) {
                throw new InvalidRequestException("temperature must be between 0 and 2");
            }
            if (maxTokens < 64 || maxTokens > 32768) {
                throw new InvalidRequestException("maxTokens must be between 64 and 32768");
            }
            LlmSettings candidate = new LlmSettings(provider, baseUrl, model, apiKey,
                    temperature, maxTokens, base.reasoningEffort(), LlmSettings.SOURCE_WEB);
            LlmGateway candidateGateway = buildGatewayStrict(candidate);
            this.settings = candidate;
            this.gateway = candidateGateway;
            log.info("LLM settings updated from web: provider={} baseUrl={} model={} "
                            + "apiKeyConfigured={} gateway={}",
                    candidate.provider(), candidate.baseUrl(), candidate.model(),
                    !Texts.isBlank(candidate.apiKey()), candidateGateway.provider());
            return view();
        });
    }

    public synchronized Mono<LlmSettingsView> reset() {
        return Mono.fromSupplier(() -> {
            LlmSettings defaults = LlmSettings.from(properties.getLlm(), LlmSettings.SOURCE_FILE);
            this.settings = defaults;
            this.gateway = buildGateway(defaults);
            log.info("LLM settings reset to configuration defaults: provider={} model={} gateway={}",
                    defaults.provider(), defaults.model(), gateway.provider());
            return view();
        });
    }

    private LlmGateway buildGatewayStrict(LlmSettings candidate) {
        if (candidate.deterministic() || Texts.isBlank(candidate.apiKey())) {
            return attachUsageRecorder(
                    new DeterministicLlmGateway("deterministic-" + candidate.model()));
        }
        try {
            return attachUsageRecorder(new SpringAiLlmGateway(
                    ModelConfiguration.deepSeekChatModel(candidate.toLlm()), candidate.model()));
        } catch (Throwable error) {
            throw new InvalidRequestException("Unable to build the model client for provider "
                    + candidate.provider() + ": " + error.getMessage());
        }
    }

    private LlmGateway buildGateway(LlmSettings candidate) {
        try {
            return buildGatewayStrict(candidate);
        } catch (RuntimeException error) {
            log.warn("Unable to build configured LLM client ({}); using deterministic fallback: {}",
                    candidate.provider(), error.getMessage());
            return attachUsageRecorder(
                    new DeterministicLlmGateway("deterministic-" + candidate.model()));
        }
    }

    private void validateBaseUrl(String baseUrl) {
        try {
            URI uri = URI.create(baseUrl);
            if (uri.getScheme() == null
                    || !("http".equalsIgnoreCase(uri.getScheme())
                            || "https".equalsIgnoreCase(uri.getScheme()))) {
                throw new InvalidRequestException("baseUrl must be an http(s) URL: " + baseUrl);
            }
        } catch (IllegalArgumentException error) {
            throw new InvalidRequestException("Invalid baseUrl: " + baseUrl);
        }
    }

    private String mask(String apiKey) {
        String trimmed = apiKey == null ? "" : apiKey.trim();
        if (trimmed.length() <= 8) {
            return "••••";
        }
        return "••••" + trimmed.substring(trimmed.length() - 4);
    }
}
