package com.example.grokbot.agent.runtime.springai;

import com.example.grokbot.agent.domain.AgentExecutionContext;
import com.example.grokbot.agent.domain.AgentResumeCommand;
import com.example.grokbot.agent.domain.AgentRunResult;
import com.example.grokbot.agent.domain.AgentRuntimeEvent;
import com.example.grokbot.agent.runtime.AgentFrameworkNames;
import com.example.grokbot.agent.runtime.AgentRuntime;
import com.example.grokbot.agent.runtime.impl.AgentRuntimeSupport;
import com.example.grokbot.common.util.Texts;
import com.example.grokbot.infrastructure.config.AutoBotProperties;
import com.example.grokbot.infrastructure.model.springai.SpringAiModelFactory;
import com.example.grokbot.tool.ToolInvoker;
import com.example.grokbot.tool.ToolRegistry;
import com.example.grokbot.tool.domain.ToolDefinition;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.core.publisher.Sinks;

/**
 * Spring AI 2.0.2 runtime adapter.
 *
 * <p>The run goes through a {@link ChatClient} (system + user prompt, optional tool callbacks) and
 * the streamed text chunks are translated into {@code Thinking} events, followed by a
 * {@code Completed} event carrying the full text. Tool callbacks are wrapped by
 * {@link PlatformToolCallback} so every framework tool call passes through the platform
 * {@link ToolInvoker} and emits {@code ToolStarted}/{@code ToolCompleted} events.
 *
 * <p>With no API key (the default) the runtime uses {@link DeterministicChatModel}; the whole
 * ChatClient pipeline still runs, offline and deterministically.
 */
@Component
public class SpringAiAgentRuntime implements AgentRuntime {

    private static final Logger log = LoggerFactory.getLogger(SpringAiAgentRuntime.class);

    private final AutoBotProperties properties;
    private final SpringAiModelFactory modelFactory;
    private final ObjectProvider<ToolRegistry> toolRegistry;
    private final ObjectProvider<ToolInvoker> toolInvoker;

    public SpringAiAgentRuntime(AutoBotProperties properties, SpringAiModelFactory modelFactory,
            ObjectProvider<ToolRegistry> toolRegistry, ObjectProvider<ToolInvoker> toolInvoker) {
        this.properties = properties;
        this.modelFactory = modelFactory;
        this.toolRegistry = toolRegistry;
        this.toolInvoker = toolInvoker;
    }

    @Override
    public String framework() {
        return AgentFrameworkNames.SPRING_AI;
    }

    @Override
    public Flux<AgentRuntimeEvent> stream(AgentExecutionContext context) {
        return Flux.defer(() -> {
            Object requestedEffort = context.metadata().get("reasoningEffort");
            ChatModel model = modelFactory
                    .create(context.agent() == null ? null : context.agent().modelId(),
                            requestedEffort == null ? null : String.valueOf(requestedEffort))
                    .orElseGet(() -> new DeterministicChatModel(properties.getLlm().getModel()));
            boolean toolsEnabled = modelFactory.realModelConfigured();
            Sinks.Many<AgentRuntimeEvent> toolEvents = Sinks.many().unicast()
                    .onBackpressureBuffer();
            Mono<List<ToolCallback>> callbacks = toolsEnabled
                    ? loadToolCallbacks(context, toolEvents)
                    : Mono.just(List.of());
            return callbacks.flatMapMany(list -> {
                ChatClient chatClient = ChatClient.builder(model).build();
                StringBuilder answer = new StringBuilder();
                Flux<AgentRuntimeEvent> main = Flux.defer(() -> {
                    ChatClient.ChatClientRequestSpec spec = chatClient.prompt()
                            .system(AgentRuntimeSupport.systemPrompt(context))
                            .user(AgentRuntimeSupport.userPrompt(context));
                    if (!list.isEmpty()) {
                        spec = spec.tools(list.toArray());
                    }
                    String modelName = context.agent() == null
                            || Texts.isBlank(context.agent().modelId())
                                    ? properties.getLlm().getModel()
                                    : context.agent().modelId();
                    String agentId = AgentRuntimeSupport.agentId(context);
                    boolean deterministicModel = model instanceof DeterministicChatModel;
                    java.util.concurrent.atomic.AtomicReference<String> lastUsage =
                            new java.util.concurrent.atomic.AtomicReference<>();
                    return spec.stream().chatResponse()
                            .concatMap(response -> {
                                List<AgentRuntimeEvent> events = new java.util.ArrayList<>();
                                var metadata = response.getMetadata();
                                if (metadata != null && metadata.getUsage() != null) {
                                    String responseModel = Texts.isBlank(metadata.getModel())
                                            ? modelName : metadata.getModel();
                                    var usage = com.example.grokbot.usage.TokenUsage.fromSpringAi(
                                            metadata.getUsage(), "spring-ai", responseModel,
                                            "agent:spring-ai", context.userId(), context.botId(),
                                            context.taskId(), context.runId(), agentId);
                                    if (usage != null && usage.totalTokens() > 0) {
                                        String key = usage.promptTokens() + ":"
                                                + usage.completionTokens() + ":"
                                                + usage.totalTokens();
                                        if (!key.equals(lastUsage.getAndSet(key))) {
                                            events.add(new AgentRuntimeEvent.UsageReported(
                                                    usage.withEstimated(deterministicModel)));
                                        }
                                    }
                                }
                                String chunk = response.getResult() == null ? null
                                        : response.getResult().getOutput().getText();
                                if (chunk != null && !chunk.isEmpty()) {
                                    answer.append(chunk);
                                    events.add(new AgentRuntimeEvent.TextDelta(chunk));
                                }
                                return Flux.fromIterable(events);
                            })
                            .concatWith(Mono.fromSupplier(() -> (AgentRuntimeEvent)
                                    new AgentRuntimeEvent.Completed(answer.toString())));
                }).doFinally(signal -> toolEvents.tryEmitComplete());
                return Flux.merge(main, toolEvents.asFlux());
            }).onErrorResume(error -> {
                log.warn("Spring AI run {} failed: {}", context.runId(), error.toString());
                return Flux.just(new AgentRuntimeEvent.Failed(messageOf(error)));
            });
        });
    }

    @Override
    public Mono<AgentRunResult> execute(AgentExecutionContext context) {
        return stream(context).collectList()
                .map(events -> AgentRuntimeSupport.toResult(AgentFrameworkNames.SPRING_AI, context,
                        events));
    }

    @Override
    public Mono<Void> cancel(String runId) {
        // ChatClient has no run handle; cancellation is driven by disposing the stream subscription.
        return Mono.empty();
    }

    @Override
    public Mono<Void> resume(String runId, AgentResumeCommand command) {
        // Spring AI tool calls execute inline; a suspended run is restarted by the task runtime.
        return Mono.empty();
    }

    @Override
    public Mono<Boolean> healthy() {
        return Mono.just(true);
    }

    private Mono<List<ToolCallback>> loadToolCallbacks(AgentExecutionContext context,
            Sinks.Many<AgentRuntimeEvent> events) {
        ToolRegistry registry = toolRegistry.getIfAvailable();
        ToolInvoker invoker = toolInvoker.getIfAvailable();
        if (registry == null || invoker == null) {
            return Mono.just(List.of());
        }
        Set<String> allowed = new HashSet<>();
        if (context.agent() != null) {
            allowed.addAll(context.agent().toolIds());
        }
        return registry.list(new ToolRegistry.ToolQuery(null, context.userId(), Boolean.TRUE))
                .filter((ToolDefinition definition) -> allowed.isEmpty()
                        || allowed.contains(definition.toolId()))
                .map(definition -> (ToolCallback) new PlatformToolCallback(definition, invoker,
                        context, events::tryEmitNext))
                .collectList()
                .<List<ToolCallback>>defaultIfEmpty(List.of())
                .onErrorResume(error -> {
                    log.warn("Unable to load Spring AI tool callbacks for run {}: {}",
                            context.runId(), error.toString());
                    return Mono.just(List.of());
                });
    }

    private static String messageOf(Throwable error) {
        if (error == null) {
            return "unknown error";
        }
        String message = error.getMessage();
        return Texts.isBlank(message) ? error.getClass().getSimpleName() : message;
    }
}
