package com.example.grokbot.tool.mcp;

import com.example.grokbot.tool.ToolExecutor;
import com.example.grokbot.tool.domain.ToolExecutionContext;
import com.example.grokbot.tool.domain.ToolExecutionResult;
import io.modelcontextprotocol.client.McpSyncClient;
import io.modelcontextprotocol.spec.McpSchema;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;

/**
 * Executor for one discovered MCP tool. The MCP SDK sync client makes blocking stdio/SSE calls, so
 * every invocation is dispatched on the bounded elastic scheduler. Content is returned as plain
 * text plus the MCP structured content when the server provides it.
 */
public final class McpToolExecutor implements ToolExecutor {

    private final String toolId;
    private final String remoteToolName;
    private final McpSyncClient client;

    public McpToolExecutor(String toolId, String remoteToolName, McpSyncClient client) {
        this.toolId = toolId;
        this.remoteToolName = remoteToolName;
        this.client = client;
    }

    @Override
    public String toolId() {
        return toolId;
    }

    @Override
    public boolean available() {
        return client != null && client.isInitialized();
    }

    @Override
    public Mono<ToolExecutionResult> execute(ToolExecutionContext context, Map<String, Object> arguments) {
        Map<String, Object> safeArguments = arguments == null ? Map.of() : arguments;
        return Mono.fromCallable(() -> client.callTool(
                        new McpSchema.CallToolRequest(remoteToolName, safeArguments)))
                .subscribeOn(Schedulers.boundedElastic())
                .map(this::toResult)
                .onErrorResume(error -> Mono.just(ToolExecutionResult.failure(
                        "MCP tool call failed: " + describe(error))));
    }

    private ToolExecutionResult toResult(McpSchema.CallToolResult result) {
        String text = text(result);
        if (Boolean.TRUE.equals(result.isError())) {
            return ToolExecutionResult.failure(text.isBlank() ? "MCP tool returned an error" : text);
        }
        Object output;
        if (result.structuredContent() != null) {
            output = Map.of("structuredContent", result.structuredContent(), "text", text);
        } else {
            output = Map.of("text", text);
        }
        Map<String, Object> metadata = new LinkedHashMap<>();
        metadata.put("mcp", true);
        metadata.put("remoteTool", remoteToolName);
        return new ToolExecutionResult(true, output, null, List.of(), metadata, 0);
    }

    private String text(McpSchema.CallToolResult result) {
        StringBuilder text = new StringBuilder();
        if (result.content() != null) {
            for (McpSchema.Content content : result.content()) {
                if (content instanceof McpSchema.TextContent textContent) {
                    if (!text.isEmpty()) {
                        text.append('\n');
                    }
                    text.append(textContent.text());
                }
            }
        }
        return text.toString();
    }

    private static String describe(Throwable error) {
        return error.getMessage() == null || error.getMessage().isBlank()
                ? error.getClass().getSimpleName() : error.getMessage();
    }
}
