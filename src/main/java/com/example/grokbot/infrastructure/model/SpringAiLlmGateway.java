package com.example.grokbot.infrastructure.model;

import com.example.grokbot.agent.runtime.LlmGateway;
import com.example.grokbot.common.util.Texts;
import com.example.grokbot.usage.TokenUsage;
import com.example.grokbot.usage.TokenUsageRecorder;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.metadata.Usage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;

/**
 * Spring AI 2.0.2 backed gateway used by brain planning, memory extraction, auto review, ensemble
 * synthesis and deliverable repair.
 *
 * <p>Both the blocking and the streaming path read {@link ChatResponse} (not only the text) so the
 * provider {@link Usage} is preserved and reported to {@link TokenUsageRecorder}. That is what
 * makes cache hits visible: DeepSeek returns them through the native usage object.
 */
public class SpringAiLlmGateway implements LlmGateway {

    private final ChatClient chatClient;
    private final ChatModel chatModel;
    private final String modelName;
    private TokenUsageRecorder usageRecorder;

    public SpringAiLlmGateway(ChatModel chatModel, String modelName) {
        this.chatModel = chatModel;
        this.chatClient = ChatClient.create(chatModel);
        this.modelName = modelName;
    }

    /** Set after construction because the recorder lives in a sibling module. */
    public void setUsageRecorder(TokenUsageRecorder usageRecorder) {
        this.usageRecorder = usageRecorder;
    }

    @Override
    public Mono<LlmResponse> complete(LlmRequest request) {
        return Mono.fromCallable(() -> {
            ChatClient.ChatClientRequestSpec spec = chatClient.prompt();
            if (request.systemPrompt() != null && !request.systemPrompt().isBlank()) {
                spec = spec.system(request.systemPrompt());
            }
            StringBuilder user = new StringBuilder();
            for (LlmGateway.Message message : request.messages()) {
                user.append('[').append(message.role()).append("] ").append(message.content())
                        .append('\n');
            }
            if (request.userPrompt() != null && !request.userPrompt().isBlank()) {
                user.append(request.userPrompt());
            }
            ChatResponse response = spec.user(user.toString()).call().chatResponse();
            Map<String, Object> usage = recordUsage(request, response, null);
            return new LlmResponse(text(response), modelName,
                    usage.isEmpty() ? Map.of("provider", provider()) : usage);
        }).subscribeOn(Schedulers.boundedElastic());
    }

    @Override
    public Flux<String> stream(LlmRequest request) {
        ChatClient.ChatClientRequestSpec spec = chatClient.prompt();
        if (request.systemPrompt() != null && !request.systemPrompt().isBlank()) {
            spec = spec.system(request.systemPrompt());
        }
        AtomicReference<String> lastUsage = new AtomicReference<>();
        return spec.user(request.userPrompt() == null ? "" : request.userPrompt())
                .stream().chatResponse()
                .doOnNext(response -> recordUsage(request, response, lastUsage))
                .map(SpringAiLlmGateway::text)
                .filter(chunk -> !chunk.isEmpty());
    }

    @Override
    public String provider() {
        return "spring-ai";
    }

    @Override
    public boolean available() {
        return chatModel != null;
    }

    private Map<String, Object> recordUsage(LlmRequest request, ChatResponse response,
            AtomicReference<String> lastUsage) {
        if (response == null || response.getMetadata() == null) {
            return Map.of();
        }
        Usage usage = response.getMetadata().getUsage();
        if (usage == null) {
            return Map.of();
        }
        String model = Texts.isBlank(response.getMetadata().getModel())
                ? modelName : response.getMetadata().getModel();
        String purpose = option(request, "purpose", "internal");
        TokenUsage tokenUsage = TokenUsage.fromSpringAi(usage, provider(), model,
                "gateway:" + purpose,
                option(request, "userId", null), option(request, "botId", null),
                option(request, "taskId", null), option(request, "runId", null),
                option(request, "agentId", null));
        if (tokenUsage == null || tokenUsage.totalTokens() <= 0) {
            return Map.of();
        }
        Map<String, Object> payload = tokenUsage.toPayload();
        if (lastUsage != null) {
            String key = tokenUsage.promptTokens() + ":" + tokenUsage.completionTokens() + ":"
                    + tokenUsage.totalTokens();
            if (key.equals(lastUsage.getAndSet(key))) {
                return payload;
            }
        }
        if (usageRecorder != null) {
            usageRecorder.record(tokenUsage);
        }
        return payload;
    }

    private static String option(LlmRequest request, String key, String fallback) {
        Object value = request.options().get(key);
        if (value == null) {
            return fallback;
        }
        String text = String.valueOf(value);
        return text.isBlank() ? fallback : text;
    }

    private static String text(ChatResponse response) {
        if (response == null || response.getResult() == null
                || response.getResult().getOutput() == null) {
            return "";
        }
        String text = response.getResult().getOutput().getText();
        return text == null ? "" : text;
    }
}
