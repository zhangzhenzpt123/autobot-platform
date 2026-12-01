package com.example.grokbot.tool.repository;

import com.example.grokbot.tool.domain.ToolDefinition;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

/** Persistence port for tool definitions. */
public interface ToolRepository {

    Mono<ToolDefinition> save(ToolDefinition definition);

    Mono<ToolDefinition> findById(String toolId);

    Flux<ToolDefinition> findAll();

    Mono<Void> delete(String toolId);
}
