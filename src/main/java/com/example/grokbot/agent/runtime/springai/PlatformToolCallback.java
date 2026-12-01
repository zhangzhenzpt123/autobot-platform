package com.example.grokbot.agent.runtime.springai;

import com.example.grokbot.agent.domain.AgentExecutionContext;
import com.example.grokbot.agent.domain.AgentRuntimeEvent;
import com.example.grokbot.agent.runtime.impl.AgentRuntimeSupport;
import com.example.grokbot.common.util.JsonUtils;
import com.example.grokbot.common.util.Texts;
import com.example.grokbot.tool.ToolInvoker;
import com.example.grokbot.tool.domain.ToolDefinition;
import com.example.grokbot.tool.domain.ToolExecutionResult;
import com.example.grokbot.tool.domain.ToolInvocation;
import java.time.Duration;
import java.util.Map;
import java.util.function.Consumer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.tool.ToolCallback;
import reactor.core.scheduler.Schedulers;

/**
 * Bridges a platform tool into a Spring AI {@link ToolCallback}.
 *
 * <p>Spring AI 2.0.2 executes tool callbacks synchronously inside the tool-calling loop, so the
 * reactive platform {@link ToolInvoker} is subscribed on the bounded elastic scheduler and awaited
 * at that synchronous boundary (the only place this adapter blocks, never on the model stream
 * itself). Tool started/completed events are pushed into the runtime event stream.
 */
public final class PlatformToolCallback implements ToolCallback {

    private static final Logger log = LoggerFactory.getLogger(PlatformToolCallback.class);
    private static final Duration TOOL_TIMEOUT = Duration.ofSeconds(60);

    private final ToolDefinition definition;
    private final ToolInvoker invoker;
    private final AgentExecutionContext run;
    private final Consumer<AgentRuntimeEvent> emitter;

    public PlatformToolCallback(ToolDefinition definition, ToolInvoker invoker,
            AgentExecutionContext run, Consumer<AgentRuntimeEvent> emitter) {
        this.definition = definition;
        this.invoker = invoker;
        this.run = run;
        this.emitter = emitter;
    }

    @Override
    public org.springframework.ai.tool.definition.ToolDefinition getToolDefinition() {
        return org.springframework.ai.tool.definition.ToolDefinition.builder()
                .name(name())
                .description(description())
                .inputSchema(inputSchema())
                .build();
    }

    @Override
    public String call(String toolInput) {
        Map<String, Object> arguments = AgentRuntimeSupport.parseObject(toolInput);
        String callId = "call_" + java.util.UUID.randomUUID().toString().replace("-", "")
                .substring(0, 16);
        emitter.accept(new AgentRuntimeEvent.ToolStarted(name(), callId, arguments));
        long begin = System.nanoTime();
        try {
            ToolInvocation invocation = new ToolInvocation(definition.toolId(), arguments,
                    AgentRuntimeSupport.toolContext(run),
                    run.runId() == null ? null : run.runId() + ":" + definition.toolId());
            ToolExecutionResult result = invokeBlocking(invocation);
            long duration = Math.max(0, (System.nanoTime() - begin) / 1_000_000L);
            Object output = result.success() ? result.output()
                    : (result.error() == null ? "ERROR" : result.error());
            if (result.success()) {
                emitter.accept(new AgentRuntimeEvent.ToolCompleted(name(), callId, output,
                        duration));
            } else {
                emitter.accept(new AgentRuntimeEvent.ToolFailed(name(), callId,
                        String.valueOf(output), duration));
            }
            return stringify(output);
        } catch (RuntimeException error) {
            long duration = Math.max(0, (System.nanoTime() - begin) / 1_000_000L);
            String message = Texts.isBlank(error.getMessage())
                    ? error.getClass().getSimpleName() : error.getMessage();
            emitter.accept(new AgentRuntimeEvent.ToolFailed(name(), callId,
                    "ERROR: " + message, duration));
            return "ERROR: " + message;
        }
    }

    private ToolExecutionResult invokeBlocking(ToolInvocation invocation) {
        return reactor.core.publisher.Mono.defer(() -> invoker.invoke(invocation))
                .subscribeOn(Schedulers.boundedElastic())
                .block(TOOL_TIMEOUT);
    }

    /** Platform tool id (used by the policy layer). */
    public String toolId() {
        return definition.toolId();
    }

    private String name() {
        String base = Texts.isBlank(definition.toolId()) ? "tool" : definition.toolId();
        String sanitized = base.replaceAll("[^A-Za-z0-9_-]", "_");
        if (sanitized.length() > 64) {
            sanitized = sanitized.substring(0, 64);
        }
        return sanitized.toLowerCase(java.util.Locale.ROOT);
    }

    private String description() {
        String base = Texts.isBlank(definition.description()) ? name() : definition.description();
        return base + " (platform tool: " + definition.toolId() + ")";
    }

    private String inputSchema() {
        Map<String, Object> schema = definition.inputSchema();
        if (schema == null || schema.isEmpty()) {
            return "{\"type\":\"object\",\"properties\":{}}";
        }
        try {
            return JsonUtils.write(schema);
        } catch (RuntimeException ex) {
            log.debug("Falling back to empty tool schema for {}", definition.toolId());
            return "{\"type\":\"object\",\"properties\":{}}";
        }
    }

    private static String stringify(Object output) {
        if (output == null) {
            return "";
        }
        if (output instanceof String text) {
            return text;
        }
        try {
            return JsonUtils.write(output);
        } catch (RuntimeException ex) {
            return String.valueOf(output);
        }
    }
}
