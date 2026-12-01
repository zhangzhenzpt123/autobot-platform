package com.example.grokbot.tool.registry;

import com.example.grokbot.common.error.NotFoundException;
import com.example.grokbot.tool.ToolRegistry;
import com.example.grokbot.tool.domain.ToolCategory;
import com.example.grokbot.tool.domain.ToolDefinition;
import com.example.grokbot.tool.repository.ToolRepository;
import java.time.Instant;
import java.util.Comparator;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;

/**
 * In-memory tool definition index backed by {@link ToolRepository}. Tool definitions are global
 * (shared by tenants); tenant isolation applies to execution arguments/sandbox state, not to the
 * catalogue itself.
 */
@Component
public class DefaultToolRegistry implements ToolRegistry {

    private final ConcurrentHashMap<String, ToolDefinition> index = new ConcurrentHashMap<>();
    private final ToolRepository repository;

    public DefaultToolRegistry(ToolRepository repository) {
        this.repository = repository;
    }

    @Override
    public Mono<Void> register(ToolDefinition definition) {
        return Mono.defer(() -> {
            if (definition == null || definition.toolId() == null || definition.toolId().isBlank()) {
                return Mono.error(new IllegalArgumentException("toolId is required to register a tool"));
            }
            index.put(definition.toolId(), definition);
            return repository.save(definition).then();
        }).subscribeOn(Schedulers.boundedElastic());
    }

    @Override
    public Mono<ToolDefinition> get(String toolId) {
        if (toolId == null || toolId.isBlank()) {
            return Mono.empty();
        }
        ToolDefinition cached = index.get(toolId);
        if (cached != null) {
            return Mono.just(cached);
        }
        return repository.findById(toolId)
                .doOnNext(definition -> index.put(definition.toolId(), definition));
    }

    @Override
    public Flux<ToolDefinition> list(ToolQuery query) {
        ToolQuery effective = query == null ? new ToolQuery(null, null, null) : query;
        return Flux.fromIterable(index.values())
                .filter(definition -> matches(effective, definition))
                .sort(Comparator.comparing(ToolDefinition::toolId));
    }

    @Override
    public Mono<Void> unregister(String toolId) {
        return Mono.fromRunnable(() -> index.remove(toolId))
                .then(repository.delete(toolId))
                .subscribeOn(Schedulers.boundedElastic());
    }

    @Override
    public Mono<ToolDefinition> setEnabled(String toolId, boolean enabled) {
        return get(toolId)
                .switchIfEmpty(Mono.error(new NotFoundException("tool", toolId)))
                .flatMap(definition -> {
                    ToolDefinition updated = new ToolDefinition(definition.toolId(), definition.name(),
                            definition.description(), definition.category(), definition.risk(),
                            definition.inputSchema(), definition.outputSchema(), definition.requiredScopes(),
                            enabled, definition.config(), definition.createdAt(), Instant.now());
                    index.put(updated.toolId(), updated);
                    return repository.save(updated);
                });
    }

    private boolean matches(ToolQuery query, ToolDefinition definition) {
        if (query.category() != null && !query.category().isBlank()) {
            try {
                ToolCategory category = ToolCategory.valueOf(query.category().trim().toUpperCase());
                if (definition.category() != category) {
                    return false;
                }
            } catch (IllegalArgumentException ignored) {
                return false;
            }
        }
        if (query.enabled() != null && definition.enabled() != query.enabled()) {
            return false;
        }
        return true;
    }
}
