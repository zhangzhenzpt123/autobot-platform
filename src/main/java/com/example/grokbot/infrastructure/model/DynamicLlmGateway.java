package com.example.grokbot.infrastructure.model;

import com.example.grokbot.agent.runtime.LlmGateway;
import java.util.List;
import java.util.Map;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

/**
 * Gateway that resolves the current {@link LlmSettingsService} gateway on every call, so a web
 * configuration change takes effect immediately without restarting the application.
 */
public class DynamicLlmGateway implements LlmGateway {

    private final LlmSettingsService settings;

    public DynamicLlmGateway(LlmSettingsService settings) {
        this.settings = settings;
    }

    private LlmGateway delegate() {
        return settings.gateway();
    }

    @Override
    public Mono<LlmResponse> complete(LlmRequest request) {
        return delegate().complete(request);
    }

    @Override
    public Flux<String> stream(LlmRequest request) {
        return delegate().stream(request);
    }

    @Override
    public Mono<String> json(LlmRequest request) {
        return delegate().json(request);
    }

    @Override
    public String provider() {
        return delegate().provider();
    }

    @Override
    public boolean available() {
        return delegate().available();
    }
}
