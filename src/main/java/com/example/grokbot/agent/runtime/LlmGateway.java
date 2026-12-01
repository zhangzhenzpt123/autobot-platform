package com.example.grokbot.agent.runtime;

import java.util.List;
import java.util.Map;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

/**
 * Model access port used by platform services (brain planner, memory extraction, auto review).
 * Agent adapters use their own framework model clients instead.
 */
public interface LlmGateway {

    Mono<LlmResponse> complete(LlmRequest request);

    Flux<String> stream(LlmRequest request);

    /** Ask the model for a JSON document matching the schema description. */
    default Mono<String> json(LlmRequest request) {
        return complete(request).map(LlmResponse::content);
    }

    String provider();

    boolean available();

    record LlmRequest(
            String systemPrompt,
            String userPrompt,
            List<Message> messages,
            double temperature,
            int maxTokens,
            Map<String, Object> options) {

        public LlmRequest {
            messages = messages == null ? List.of() : List.copyOf(messages);
            options = options == null ? Map.of() : Map.copyOf(options);
        }

        public static LlmRequest of(String systemPrompt, String userPrompt) {
            return new LlmRequest(systemPrompt, userPrompt, List.of(), 0.2, 1200, Map.of());
        }
    }

    record Message(String role, String content) {
    }

    record LlmResponse(String content, String model, Map<String, Object> usage) {
        public LlmResponse {
            usage = usage == null ? Map.of() : Map.copyOf(usage);
        }
    }
}
