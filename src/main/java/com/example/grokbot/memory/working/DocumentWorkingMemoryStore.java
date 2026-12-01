package com.example.grokbot.memory.working;

import com.example.grokbot.common.persistence.Collections;
import com.example.grokbot.infrastructure.persistence.DocumentStore;
import com.example.grokbot.memory.domain.AgentMemory;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import reactor.core.publisher.Mono;

/**
 * Document backed L1 working memory. It uses the same {@link DocumentStore} as the rest of the
 * platform, so with {@code grokbot.persistence.mode=mongo} working memory survives process restarts
 * and is shared by every pod instead of living in a single JVM.
 */
public final class DocumentWorkingMemoryStore implements WorkingMemoryStore {

    private static final String COLLECTION = Collections.MEMORY_WORKING;

    private final DocumentStore store;
    private final int maxItems;
    private final Duration ttl;

    public DocumentWorkingMemoryStore(DocumentStore store, int maxItems, Duration ttl) {
        this.store = store;
        this.maxItems = maxItems <= 0 ? 50 : maxItems;
        this.ttl = ttl == null ? Duration.ofHours(12) : ttl;
    }

    @Override
    public Mono<Void> put(AgentMemory memory) {
        if (memory == null || memory.userId() == null || memory.userId().isBlank()) {
            return Mono.empty();
        }
        return store.save(COLLECTION, memory.memoryId(), memory)
                .then(trim(memory))
                .onErrorResume(error -> Mono.empty());
    }

    @Override
    public Mono<List<AgentMemory>> recent(String userId, String botId, String conversationId, int limit) {
        if (userId == null || userId.isBlank()) {
            return Mono.just(List.of());
        }
        int effectiveLimit = limit <= 0 ? 10 : Math.min(limit, Math.max(1, maxItems));
        return store.find(COLLECTION, filter(userId, botId, conversationId),
                        Map.of("createdAt", -1), effectiveLimit, 0, AgentMemory.class)
                .collectList()
                .onErrorResume(error -> Mono.just(List.of()));
    }

    @Override
    public Mono<Void> remove(String userId, String botId, String conversationId, String memoryId) {
        if (userId == null || userId.isBlank() || memoryId == null || memoryId.isBlank()) {
            return Mono.empty();
        }
        Map<String, Object> filter = filter(userId, botId, conversationId);
        filter.put("_id", memoryId);
        return store.delete(COLLECTION, filter).then();
    }

    @Override
    public Mono<Void> clear(String userId, String botId, String conversationId) {
        if (userId == null || userId.isBlank()) {
            return Mono.empty();
        }
        return store.delete(COLLECTION, filter(userId, botId, conversationId)).then();
    }

    @Override
    public Mono<Long> size() {
        return store.count(COLLECTION, Map.of());
    }

    @Override
    public Mono<Long> prune() {
        Instant cutoff = Instant.now().minus(ttl);
        return store.delete(COLLECTION, Map.of("createdAt", Map.of("$lt", cutoff)))
                .onErrorResume(error -> Mono.just(0L));
    }

    /** Keeps one conversation bucket bounded without a scan over every tenant. */
    private Mono<Void> trim(AgentMemory memory) {
        return store.find(COLLECTION, filter(memory.userId(), memory.botId(), memory.conversationId()),
                        Map.of("createdAt", 1), 0, 0, AgentMemory.class)
                .count()
                .flatMap(count -> {
                    long excess = count - maxItems;
                    if (excess <= 0) {
                        return Mono.empty();
                    }
                    return store.find(COLLECTION,
                                    filter(memory.userId(), memory.botId(), memory.conversationId()),
                                    Map.of("createdAt", 1), (int) Math.min(excess, 100), 0,
                                    AgentMemory.class)
                            .flatMap(old -> store.delete(COLLECTION,
                                    Map.of("_id", old.memoryId())))
                            .then();
                });
    }

    private static Map<String, Object> filter(String userId, String botId, String conversationId) {
        Map<String, Object> filter = new LinkedHashMap<>();
        filter.put("userId", userId);
        if (botId != null && !botId.isBlank()) {
            filter.put("botId", botId);
        }
        if (conversationId != null && !conversationId.isBlank()) {
            filter.put("conversationId", conversationId);
        }
        return filter;
    }
}
