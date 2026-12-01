package com.example.grokbot.agent.orchestration;

import com.example.grokbot.agent.domain.AgentExecutionContext;
import com.example.grokbot.agent.domain.AgentResumeCommand;
import com.example.grokbot.agent.domain.AgentRunResult;
import com.example.grokbot.agent.domain.AgentRuntimeEvent;
import com.example.grokbot.agent.runtime.AgentRuntime;
import com.example.grokbot.agent.runtime.AgentRuntimeRegistry;
import com.example.grokbot.agent.runtime.impl.AgentRuntimeSupport;
import com.example.grokbot.common.util.Texts;
import com.example.grokbot.memory.MemoryService;
import com.example.grokbot.memory.domain.MemoryQuery;
import java.util.LinkedHashMap;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

/**
 * Worker agent: executes one subtask with the configured framework runtime, enriched with memory
 * context. It is the only component that resolves a runtime instance for delegated work.
 */
@Component
public class WorkerAgent {

    private static final Logger log = LoggerFactory.getLogger(WorkerAgent.class);

    private final AgentRuntimeRegistry runtimeRegistry;
    private final ObjectProvider<MemoryService> memoryService;

    public WorkerAgent(AgentRuntimeRegistry runtimeRegistry,
            ObjectProvider<MemoryService> memoryService) {
        this.runtimeRegistry = runtimeRegistry;
        this.memoryService = memoryService;
    }

    /** Framework that will execute this context (metadata > agent config > registry default). */
    public String resolveFramework(AgentExecutionContext context) {
        String override = AgentRuntimeSupport.frameworkOverride(context);
        if (!Texts.isBlank(override)) {
            return override;
        }
        return runtimeRegistry.defaultRuntime().framework();
    }

    /** Stream the subtask through the resolved runtime with memory context injected. */
    public Flux<AgentRuntimeEvent> stream(AgentExecutionContext context) {
        return Flux.defer(() -> memoryContext(context).flatMapMany(memory -> {
            AgentExecutionContext enriched = memory.isBlank() ? context
                    : withContextBlock(context, memory);
            String framework = resolveFramework(enriched);
            AgentRuntime runtime = runtimeRegistry.get(framework);
            return runtime.stream(enriched).onErrorResume(error -> {
                log.warn("Worker runtime {} failed for run {}: {}", framework, context.runId(),
                        error.toString());
                return Flux.just(new AgentRuntimeEvent.Failed(messageOf(error)));
            });
        }));
    }

    /** Execute the subtask and return the terminal result. */
    public Mono<AgentRunResult> execute(AgentExecutionContext context) {
        return Flux.defer(() -> memoryContext(context).flatMapMany(memory -> {
            AgentExecutionContext enriched = memory.isBlank() ? context
                    : withContextBlock(context, memory);
            AgentRuntime runtime = runtimeRegistry.get(resolveFramework(enriched));
            return runtime.stream(enriched);
        })).collectList()
                .map(events -> AgentRuntimeSupport.toResult(resolveFramework(context), context,
                        events));
    }

    /** Best effort cancellation through the resolved runtime. */
    public Mono<Void> cancel(AgentExecutionContext context) {
        if (context.runId() == null) {
            return Mono.empty();
        }
        return runtimeRegistry.get(resolveFramework(context)).cancel(context.runId());
    }

    /** Best effort resume through the resolved runtime. */
    public Mono<Void> resume(AgentExecutionContext context, AgentResumeCommand command) {
        if (context.runId() == null) {
            return Mono.empty();
        }
        return runtimeRegistry.get(resolveFramework(context)).resume(context.runId(), command);
    }

    private Mono<String> memoryContext(AgentExecutionContext context) {
        Object existing = context.metadata().get("contextBlock");
        if (existing instanceof String text && !text.isBlank()) {
            // The shared AgentContextAssembler already injected memory (plus summary, deliverables
            // and attachments). Do not duplicate it.
            return Mono.just("");
        }
        MemoryService service = memoryService.getIfAvailable();
        if (service == null) {
            return Mono.just("");
        }
        MemoryQuery query = MemoryQuery.forConversation(context.userId(), context.botId(),
                context.conversationId(), context.goal());
        return service.renderContext(query)
                .onErrorResume(error -> {
                    log.debug("Memory recall failed for run {}: {}", context.runId(),
                            error.toString());
                    return Mono.just("");
                })
                .defaultIfEmpty("");
    }

    private AgentExecutionContext withContextBlock(AgentExecutionContext context, String block) {
        Map<String, Object> metadata = new LinkedHashMap<>(context.metadata());
        metadata.put("contextBlock", block);
        return new AgentExecutionContext(context.userId(), context.botId(), context.taskId(),
                context.runId(), context.conversationId(), context.parentTaskId(), context.goal(),
                context.agent(), metadata);
    }

    private static String messageOf(Throwable error) {
        if (error == null) {
            return "unknown error";
        }
        String message = error.getMessage();
        return Texts.isBlank(message) ? error.getClass().getSimpleName() : message;
    }
}
