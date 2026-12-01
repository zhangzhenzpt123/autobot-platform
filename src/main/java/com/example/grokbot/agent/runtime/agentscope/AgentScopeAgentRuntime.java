package com.example.grokbot.agent.runtime.agentscope;

import com.example.grokbot.agent.domain.AgentDefinition;
import com.example.grokbot.agent.domain.AgentExecutionContext;
import com.example.grokbot.agent.domain.AgentResumeCommand;
import com.example.grokbot.agent.domain.AgentRunResult;
import com.example.grokbot.agent.domain.AgentRuntimeEvent;
import com.example.grokbot.agent.runtime.AgentFrameworkNames;
import com.example.grokbot.agent.runtime.AgentRuntime;
import com.example.grokbot.agent.runtime.impl.AgentRuntimeSupport;
import com.example.grokbot.common.util.Ids;
import com.example.grokbot.common.util.Texts;
import com.example.grokbot.infrastructure.config.AutoBotProperties;
import com.example.grokbot.infrastructure.model.agentscope.AgentScopeModelFactory;
import com.example.grokbot.tool.ToolInvoker;
import com.example.grokbot.tool.ToolRegistry;
import com.example.grokbot.tool.domain.ToolDefinition;
import io.agentscope.core.ReActAgent;
import io.agentscope.core.agent.RuntimeContext;
import io.agentscope.core.message.UserMessage;
import io.agentscope.core.model.Model;
import io.agentscope.core.tool.Toolkit;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

/**
 * Real AgentScope 2.0.4 runtime adapter.
 *
 * <p>Every run builds a fresh {@link ReActAgent} (agents are disposable, task/run state is durable
 * elsewhere). Platform tools are registered into the AgentScope {@link Toolkit} as
 * {@link PlatformAgentTool}s so framework tool calls always pass through the platform
 * {@link ToolInvoker}. Native {@code AgentEvent}s are translated into
 * {@link AgentRuntimeEvent}s by {@link AgentScopeEventTranslator}.
 *
 * <p>When no OpenAI compatible key is configured (the default), the run uses the deterministic
 * {@link DeterministicAgentScopeModel}: the real ReAct loop still executes, but offline and
 * reproducibly.
 */
@Component
public class AgentScopeAgentRuntime implements AgentRuntime {

    private static final Logger log = LoggerFactory.getLogger(AgentScopeAgentRuntime.class);

    private final AutoBotProperties properties;
    private final AgentScopeModelFactory modelFactory;
    private final ObjectProvider<ToolRegistry> toolRegistry;
    private final ObjectProvider<ToolInvoker> toolInvoker;
    private final Map<String, ReActAgent> activeAgents = new ConcurrentHashMap<>();
    private final Map<String, AgentResumeCommand> resumeCommands = new ConcurrentHashMap<>();
    /** Per-runtime AgentScope state store (session = runId); swap for a durable store in prod. */
    private final io.agentscope.core.state.InMemoryAgentStateStore stateStore =
            new io.agentscope.core.state.InMemoryAgentStateStore();

    public AgentScopeAgentRuntime(AutoBotProperties properties, AgentScopeModelFactory modelFactory,
            ObjectProvider<ToolRegistry> toolRegistry, ObjectProvider<ToolInvoker> toolInvoker) {
        this.properties = properties;
        this.modelFactory = modelFactory;
        this.toolRegistry = toolRegistry;
        this.toolInvoker = toolInvoker;
    }

    @Override
    public String framework() {
        return AgentFrameworkNames.AGENTSCOPE;
    }

    @Override
    public Flux<AgentRuntimeEvent> stream(AgentExecutionContext context) {
        return Flux.defer(() -> {
            String runId = Texts.isBlank(context.runId())
                    ? Ids.newId("run") : context.runId();
            Object requestedEffort = context.metadata().get("reasoningEffort");
            Model model = modelFactory.create(context.agent() == null ? null
                            : context.agent().modelId(),
                            requestedEffort == null ? null : String.valueOf(requestedEffort))
                    .orElseGet(() -> new DeterministicAgentScopeModel(
                            properties.getLlm().getModel()));
            return loadTools(context).flatMapMany(tools -> {
                Toolkit toolkit = new Toolkit();
                ToolInvoker invoker = toolInvoker.getIfAvailable();
                if (invoker != null) {
                    for (ToolDefinition definition : tools) {
                        toolkit.registerAgentTool(new PlatformAgentTool(definition, invoker, context));
                    }
                }
                ReActAgent agent = buildAgent(context, model, toolkit);
                activeAgents.put(runId, agent);
                AgentScopeEventTranslator translator = new AgentScopeEventTranslator();
                RuntimeContext runtimeContext = RuntimeContext.builder()
                        .sessionId(runId)
                        .userId(context.userId())
                        .put("runId", runId)
                        .put("taskId", context.taskId())
                        .put("agentId", AgentRuntimeSupport.agentId(context))
                        .build();
                UserMessage input = new UserMessage(AgentRuntimeSupport.userPrompt(context));
                String modelName = Texts.isBlank(context.agent() == null ? null
                        : context.agent().modelId())
                                ? properties.getLlm().getModel()
                                : context.agent().modelId();
                String agentId = AgentRuntimeSupport.agentId(context);
                boolean deterministicModel = model instanceof DeterministicAgentScopeModel;
                return agent.streamEvents(input, runtimeContext)
                        .concatMap(event -> {
                            List<AgentRuntimeEvent> emitted = new ArrayList<>();
                            if (event instanceof io.agentscope.core.event.ModelCallEndEvent ended
                                    && ended.getUsage() != null) {
                                var usage = com.example.grokbot.usage.TokenUsage.fromAgentScope(
                                        ended.getUsage(), "agentscope", modelName,
                                        "agent:agentscope", context.userId(), context.botId(),
                                        context.taskId(), runId, agentId);
                                if (usage != null && usage.totalTokens() > 0) {
                                    emitted.add(new AgentRuntimeEvent.UsageReported(
                                            usage.withEstimated(deterministicModel)));
                                }
                            }
                            emitted.addAll(translator.translate(event));
                            return Flux.fromIterable(emitted);
                        })
                        .onErrorResume(error -> {
                            translator.markTerminated();
                            log.warn("AgentScope run {} failed: {}", runId, error.toString());
                            return Flux.just(new AgentRuntimeEvent.Failed(messageOf(error)));
                        })
                        .doFinally(signal -> {
                            activeAgents.remove(runId);
                            resumeCommands.remove(runId);
                            try {
                                agent.close();
                            } catch (RuntimeException ex) {
                                log.debug("Ignoring AgentScope close failure for run {}: {}", runId,
                                        ex.toString());
                            }
                        });
            });
        });
    }

    @Override
    public Mono<AgentRunResult> execute(AgentExecutionContext context) {
        return stream(context).collectList()
                .map(events -> AgentRuntimeSupport.toResult(AgentFrameworkNames.AGENTSCOPE,
                        context, events));
    }

    @Override
    public Mono<Void> cancel(String runId) {
        return Mono.fromRunnable(() -> {
            ReActAgent agent = runId == null ? null : activeAgents.remove(runId);
            if (agent != null) {
                try {
                    agent.interrupt();
                } catch (RuntimeException ex) {
                    log.debug("Ignoring AgentScope interrupt failure for run {}: {}", runId,
                            ex.toString());
                }
            }
        });
    }

    /**
     * Best effort resume. AgentScope resumes an interrupted/approval-suspended call by issuing a
     * second call carrying the confirmation payload; this adapter records the command so a
     * subsequent attempt can pick it up, and interrupts the in-flight agent when it is still
     * running. Runs that already terminated stay terminated.
     */
    @Override
    public Mono<Void> resume(String runId, AgentResumeCommand command) {
        return Mono.fromRunnable(() -> {
            if (runId == null || command == null) {
                return;
            }
            resumeCommands.put(runId, command);
            ReActAgent agent = activeAgents.get(runId);
            if (agent != null) {
                try {
                    agent.interrupt();
                } catch (RuntimeException ex) {
                    log.debug("Ignoring AgentScope interrupt on resume for run {}: {}", runId,
                            ex.toString());
                }
            }
        });
    }

    @Override
    public Mono<Boolean> healthy() {
        return Mono.just(true);
    }

    /** Resume command recorded for a run (diagnostics / recovery integration). */
    public AgentResumeCommand pendingResume(String runId) {
        return runId == null ? null : resumeCommands.get(runId);
    }

    private ReActAgent buildAgent(AgentExecutionContext context, Model model, Toolkit toolkit) {
        int maxIters = Math.max(1, properties.getAgent().getMaxIters());
        String name = safeName(AgentRuntimeSupport.agentName(context));
        AgentDefinition agent = context.agent();
        ReActAgent.Builder builder = ReActAgent.builder()
                .name(name)
                .sysPrompt(AgentRuntimeSupport.systemPrompt(context))
                .model(model)
                .toolkit(toolkit)
                .stateStore(stateStore)
                .maxIters(maxIters);
        if (agent != null && !Texts.isBlank(agent.role())) {
            builder.description(agent.role());
        }
        return builder.build();
    }

    private Mono<List<ToolDefinition>> loadTools(AgentExecutionContext context) {
        ToolRegistry registry = toolRegistry.getIfAvailable();
        if (registry == null) {
            return Mono.just(List.of());
        }
        Set<String> allowed = new HashSet<>();
        if (context.agent() != null) {
            allowed.addAll(context.agent().toolIds());
        }
        return registry.list(new ToolRegistry.ToolQuery(null, context.userId(), Boolean.TRUE))
                .filter(definition -> allowed.isEmpty() || allowed.contains(definition.toolId()))
                .collectList()
                .<List<ToolDefinition>>defaultIfEmpty(List.of())
                .onErrorResume(error -> {
                    log.warn("Unable to load platform tools for run {}: {}", context.runId(),
                            error.toString());
                    return Mono.just(List.of());
                });
    }

    private static String safeName(String value) {
        String base = Texts.isBlank(value) ? "agent" : value;
        String sanitized = base.replaceAll("[^A-Za-z0-9_-]", "_");
        if (sanitized.length() > 48) {
            sanitized = sanitized.substring(0, 48);
        }
        return sanitized.toLowerCase(Locale.ROOT).isBlank() ? "agent" : sanitized;
    }

    private static String messageOf(Throwable error) {
        if (error == null) {
            return "unknown error";
        }
        String message = error.getMessage();
        return Texts.isBlank(message) ? error.getClass().getSimpleName() : message;
    }
}
