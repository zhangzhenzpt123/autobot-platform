package com.example.grokbot.tool.registry;

import com.example.grokbot.common.persistence.Collections;
import com.example.grokbot.infrastructure.persistence.DocumentStore;
import com.example.grokbot.tool.domain.ToolDefinition;
import com.example.grokbot.tool.repository.ToolRepository;
import java.util.Map;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

/** {@link ToolRepository} adapter on the shared document store (collection {@code tool_definitions}). */
@Component
public class DocumentToolRepository implements ToolRepository {

    private static final String COLLECTION = Collections.TOOL_DEFINITIONS;

    private final DocumentStore store;

    public DocumentToolRepository(DocumentStore store) {
        this.store = store;
    }

    @Override
    public Mono<ToolDefinition> save(ToolDefinition definition) {
        if (definition == null || definition.toolId() == null || definition.toolId().isBlank()) {
            return Mono.error(new IllegalArgumentException("toolId is required"));
        }
        return store.save(COLLECTION, definition.toolId(), definition);
    }

    @Override
    public Mono<ToolDefinition> findById(String toolId) {
        if (toolId == null || toolId.isBlank()) {
            return Mono.empty();
        }
        return store.findById(COLLECTION, toolId, ToolDefinition.class)
                .flatMap(found -> found.map(Mono::just).orElseGet(Mono::empty));
    }

    @Override
    public Flux<ToolDefinition> findAll() {
        return store.find(COLLECTION, Map.of(), Map.of("toolId", 1), 0, 0, ToolDefinition.class);
    }

    @Override
    public Mono<Void> delete(String toolId) {
        if (toolId == null || toolId.isBlank()) {
            return Mono.empty();
        }
        return store.delete(COLLECTION, Map.of("_id", toolId)).then();
    }
}
