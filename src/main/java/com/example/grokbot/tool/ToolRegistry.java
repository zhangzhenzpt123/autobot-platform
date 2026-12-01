package com.example.grokbot.tool;

import com.example.grokbot.tool.domain.ToolDefinition;
import java.util.List;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

/** Registry of available tools (built-in, MCP synced, custom). */
public interface ToolRegistry {

    Mono<Void> register(ToolDefinition definition);

    Mono<ToolDefinition> get(String toolId);

    Flux<ToolDefinition> list(ToolQuery query);

    Mono<Void> unregister(String toolId);

    Mono<ToolDefinition> setEnabled(String toolId, boolean enabled);

    record ToolQuery(String category, String userId, Boolean enabled) {
    }
}
