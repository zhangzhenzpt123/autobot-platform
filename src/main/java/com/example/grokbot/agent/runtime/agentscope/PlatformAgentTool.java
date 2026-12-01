package com.example.grokbot.agent.runtime.agentscope;

import com.example.grokbot.agent.domain.AgentExecutionContext;
import com.example.grokbot.common.util.Texts;
import com.example.grokbot.tool.ToolInvoker;
import com.example.grokbot.tool.domain.ToolDefinition;
import com.example.grokbot.tool.domain.ToolExecutionResult;
import com.example.grokbot.tool.domain.ToolInvocation;
import io.agentscope.core.message.TextBlock;
import io.agentscope.core.message.ToolResultBlock;
import io.agentscope.core.message.ToolResultState;
import io.agentscope.core.message.ToolUseBlock;
import io.agentscope.core.tool.AgentTool;
import io.agentscope.core.tool.ToolCallParam;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import reactor.core.publisher.Mono;

/**
 * Bridges one platform tool (registered in {@link com.example.grokbot.tool.ToolRegistry}) into an
 * AgentScope {@link AgentTool} so framework tool calls flow through the platform
 * {@link ToolInvoker}: tenant scoping, policy, approval gate, idempotency and events all stay
 * inside the platform layer.
 */
public final class PlatformAgentTool implements AgentTool {

    private final ToolDefinition definition;
    private final ToolInvoker invoker;
    private final AgentExecutionContext run;
    private final String modelName;

    public PlatformAgentTool(ToolDefinition definition, ToolInvoker invoker,
            AgentExecutionContext run) {
        this.definition = definition;
        this.invoker = invoker;
        this.run = run;
        this.modelName = sanitize(definition.toolId());
    }

    /** OpenAI compatible tool name (letters, digits, underscore, dash). */
    public String modelName() {
        return modelName;
    }

    @Override
    public String getName() {
        return modelName;
    }

    @Override
    public String getDescription() {
        String description = definition.description();
        String base = Texts.isBlank(description) ? definition.name() : description;
        return (base == null ? modelName : base) + " (platform tool: " + definition.toolId() + ")";
    }

    @Override
    public Map<String, Object> getParameters() {
        Map<String, Object> schema = definition.inputSchema();
        if (schema == null || schema.isEmpty() || !schema.containsKey("type")) {
            Map<String, Object> fallback = new LinkedHashMap<>();
            fallback.put("type", "object");
            fallback.put("properties", schema == null ? Map.of() : schema);
            return fallback;
        }
        return schema;
    }

    @Override
    public Mono<ToolResultBlock> callAsync(ToolCallParam param) {
        Map<String, Object> arguments = param.getInput() == null ? Map.of() : param.getInput();
        ToolUseBlock toolUse = param.getToolUseBlock();
        String callId = toolUse == null ? null : toolUse.getId();
        String idempotencyKey = run.runId() == null ? null
                : run.runId() + ":" + definition.toolId() + ":" + (callId == null ? "" : callId);
        ToolInvocation invocation = new ToolInvocation(definition.toolId(), arguments,
                com.example.grokbot.agent.runtime.impl.AgentRuntimeSupport.toolContext(run),
                idempotencyKey);
        return Mono.defer(() -> invoker.invoke(invocation))
                .map(result -> toBlock(toolUse, result))
                .onErrorResume(error -> Mono.just(errorBlock(toolUse, messageOf(error))));
    }

    private ToolResultBlock toBlock(ToolUseBlock toolUse, ToolExecutionResult result) {
        String output = result.success()
                ? stringify(result.output())
                : "ERROR: " + (result.error() == null ? "tool execution failed" : result.error());
        return block(toolUse, output, result.success() ? ToolResultState.SUCCESS : ToolResultState.ERROR);
    }

    private ToolResultBlock errorBlock(ToolUseBlock toolUse, String error) {
        return block(toolUse, "ERROR: " + error, ToolResultState.ERROR);
    }

    private ToolResultBlock block(ToolUseBlock toolUse, String output, ToolResultState state) {
        String id = toolUse == null ? null : toolUse.getId();
        String name = toolUse == null ? modelName : toolUse.getName();
        return ToolResultBlock.builder()
                .id(id)
                .name(name)
                .output(List.of(TextBlock.builder().text(output).build()))
                .state(state)
                .build();
    }

    private static String stringify(Object output) {
        if (output == null) {
            return "";
        }
        if (output instanceof String text) {
            return text;
        }
        try {
            return com.example.grokbot.common.util.JsonUtils.write(output);
        } catch (RuntimeException ex) {
            return String.valueOf(output);
        }
    }

    private static String messageOf(Throwable error) {
        if (error == null) {
            return "unknown error";
        }
        String message = error.getMessage();
        return Texts.isBlank(message) ? error.getClass().getSimpleName() : message;
    }

    private static String sanitize(String value) {
        String base = Texts.isBlank(value) ? "tool" : value;
        String sanitized = base.replaceAll("[^A-Za-z0-9_-]", "_");
        if (sanitized.length() > 64) {
            sanitized = sanitized.substring(0, 64);
        }
        return sanitized.toLowerCase(Locale.ROOT);
    }
}
