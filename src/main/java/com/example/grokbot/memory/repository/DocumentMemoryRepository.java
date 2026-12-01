package com.example.grokbot.memory.repository;

import com.example.grokbot.common.enums.MemoryLayer;
import com.example.grokbot.common.error.InvalidRequestException;
import com.example.grokbot.common.persistence.Collections;
import com.example.grokbot.infrastructure.persistence.DocumentStore;
import com.example.grokbot.memory.domain.AgentMemory;
import com.example.grokbot.memory.domain.MemoryQuery;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

/**
 * {@link MemoryRepository} adapter on top of the shared {@link DocumentStore}. Every query is
 * scoped by {@code userId} so a memory can never leak across tenants. Enum values are queried by
 * name, matching the JSON representation produced by the shared mapper.
 */
@Component
public class DocumentMemoryRepository implements MemoryRepository {

    private static final String COLLECTION = Collections.BOT_MEMORIES;

    private final DocumentStore store;

    public DocumentMemoryRepository(DocumentStore store) {
        this.store = store;
    }

    @Override
    public Mono<AgentMemory> save(AgentMemory memory) {
        if (memory == null || memory.memoryId() == null || memory.memoryId().isBlank()) {
            return Mono.error(new InvalidRequestException("memoryId is required to persist a memory"));
        }
        requireTenant(memory.userId());
        return store.save(COLLECTION, memory.memoryId(), memory);
    }

    @Override
    public Mono<AgentMemory> findById(String memoryId) {
        if (memoryId == null || memoryId.isBlank()) {
            return Mono.empty();
        }
        return store.findById(COLLECTION, memoryId, AgentMemory.class)
                .flatMap(found -> found.map(Mono::just).orElseGet(Mono::empty));
    }

    @Override
    public Flux<AgentMemory> find(MemoryQuery query, int limit) {
        return Flux.defer(() -> {
            requireTenant(query == null ? null : query.userId());
            Map<String, Object> filter = filterFor(query);
            return store.find(COLLECTION, filter, Map.of("updatedAt", -1), limit, 0, AgentMemory.class);
        });
    }

    @Override
    public Flux<AgentMemory> findByScope(String userId, String botId, int limit, int offset) {
        return Flux.defer(() -> {
            requireTenant(userId);
            Map<String, Object> filter = tenantFilter(userId, botId, null);
            return store.find(COLLECTION, filter, Map.of("updatedAt", -1), limit,
                    Math.max(0, offset), AgentMemory.class);
        });
    }

    @Override
    public Mono<AgentMemory> findByContentHash(String userId, String botId, MemoryLayer layer,
            String conversationId, String contentHash) {
        return Flux.defer(() -> {
            requireTenant(userId);
            if (contentHash == null || contentHash.isBlank()) {
                return Flux.<AgentMemory>empty();
            }
            Map<String, Object> filter = tenantFilter(userId, botId, null);
            if (layer != null) {
                filter.put("layer", layer.name());
            }
            if (layer == MemoryLayer.WORKING && conversationId != null
                    && !conversationId.isBlank()) {
                filter.put("conversationId", conversationId);
            }
            filter.put("metadata.contentHash", contentHash);
            return store.find(COLLECTION, filter, Map.of("updatedAt", -1), 1, 0, AgentMemory.class);
        }).next();
    }

    @Override
    public Mono<Boolean> deleteById(String userId, String memoryId) {
        if (memoryId == null || memoryId.isBlank()) {
            return Mono.just(false);
        }
        return Mono.defer(() -> {
            requireTenant(userId);
            return store.delete(COLLECTION, Map.of("_id", memoryId, "userId", userId))
                    .map(count -> count != null && count > 0);
        });
    }

    @Override
    public Mono<Long> deleteByScope(String userId, String botId, String projectId) {
        return Mono.defer(() -> {
            requireTenant(userId);
            return store.delete(COLLECTION, tenantFilter(userId, botId, projectId));
        });
    }

    @Override
    public Mono<Boolean> touch(String memoryId, Instant now) {
        if (memoryId == null || memoryId.isBlank()) {
            return Mono.just(false);
        }
        Instant timestamp = now == null ? Instant.now() : now;
        Map<String, Object> update = new LinkedHashMap<>();
        update.put("$inc", Map.of("accessCount", 1));
        update.put("$set", Map.of("lastAccessedAt", timestamp));
        return store.updateFirst(COLLECTION, Map.of("_id", memoryId), update);
    }

    private Map<String, Object> filterFor(MemoryQuery query) {
        Map<String, Object> filter = tenantFilter(query.userId(), query.botId(), query.projectId());
        // Long term memory is deliberately cross-conversation: scoping every recall to the current
        // conversation would hide everything the agent learned earlier. Only an explicit L1 query
        // is conversation scoped.
        if (query.workingOnly() && query.conversationId() != null
                && !query.conversationId().isBlank()) {
            filter.put("conversationId", query.conversationId());
        }
        if (query.layers() != null && !query.layers().isEmpty()) {
            filter.put("layer", Map.of("$in", query.layers().stream().map(Enum::name).toList()));
        }
        if (query.types() != null && !query.types().isEmpty()) {
            filter.put("type", Map.of("$in", query.types().stream().map(Enum::name).toList()));
        }
        // minImportance is enforced by MemoryService, not by the store: pinned memories must stay
        // recallable even below the threshold, and validity/confidence are lifecycle concerns.
        return filter;
    }

    private Map<String, Object> tenantFilter(String userId, String botId, String projectId) {
        Map<String, Object> filter = new LinkedHashMap<>();
        filter.put("userId", userId);
        if (botId != null && !botId.isBlank()) {
            filter.put("botId", botId);
        }
        if (projectId != null && !projectId.isBlank()) {
            filter.put("projectId", projectId);
        }
        return filter;
    }

    private static void requireTenant(String userId) {
        if (userId == null || userId.isBlank()) {
            throw new InvalidRequestException("userId is required for every memory query (tenant isolation)");
        }
    }
}
