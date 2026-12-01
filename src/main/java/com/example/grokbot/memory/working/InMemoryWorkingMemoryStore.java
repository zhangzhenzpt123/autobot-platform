package com.example.grokbot.memory.working;

import com.example.grokbot.memory.domain.AgentMemory;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.Iterator;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import reactor.core.publisher.Mono;

/**
 * Bounded, TTL aware, tenant scoped working memory. The bucket key always contains the user id so
 * two tenants can never observe each other's L1 entries even when bot/conversation ids collide.
 */
public final class InMemoryWorkingMemoryStore implements WorkingMemoryStore {

    private final ConcurrentHashMap<String, Deque<AgentMemory>> buckets = new ConcurrentHashMap<>();
    private final int maxItems;
    private final Duration ttl;

    public InMemoryWorkingMemoryStore() {
        this(50, Duration.ofHours(12));
    }

    public InMemoryWorkingMemoryStore(int maxItems, Duration ttl) {
        this.maxItems = maxItems <= 0 ? 50 : maxItems;
        this.ttl = ttl == null ? Duration.ofHours(12) : ttl;
    }

    @Override
    public Mono<Void> put(AgentMemory memory) {
        return Mono.fromRunnable(() -> {
            if (memory == null || memory.userId() == null || memory.userId().isBlank()) {
                return;
            }
            Deque<AgentMemory> bucket = bucket(memory.userId(), memory.botId(), memory.conversationId());
            synchronized (bucket) {
                prune(bucket);
                bucket.addLast(memory);
                while (bucket.size() > maxItems) {
                    bucket.removeFirst();
                }
            }
        });
    }

    @Override
    public Mono<List<AgentMemory>> recent(String userId, String botId, String conversationId, int limit) {
        return Mono.fromSupplier(() -> {
            if (userId == null || userId.isBlank()) {
                return List.of();
            }
            Deque<AgentMemory> bucket = buckets.get(key(userId, botId, conversationId));
            if (bucket == null) {
                return List.of();
            }
            int effectiveLimit = limit <= 0 ? 10 : limit;
            synchronized (bucket) {
                prune(bucket);
                List<AgentMemory> result = new ArrayList<>();
                var iterator = bucket.descendingIterator();
                while (iterator.hasNext() && result.size() < effectiveLimit) {
                    result.add(iterator.next());
                }
                return result;
            }
        });
    }

    @Override
    public Mono<Void> clear(String userId, String botId, String conversationId) {
        return Mono.fromRunnable(() -> {
            if (userId == null || userId.isBlank()) {
                return;
            }
            if (conversationId != null && !conversationId.isBlank()) {
                buckets.remove(key(userId, botId, conversationId));
                return;
            }
            String prefix = tenantPrefix(userId, botId);
            buckets.keySet().removeIf(bucketKey -> bucketKey.startsWith(prefix));
        });
    }

    @Override
    public Mono<Void> remove(String userId, String botId, String conversationId, String memoryId) {
        return Mono.fromRunnable(() -> {
            if (userId == null || userId.isBlank() || memoryId == null || memoryId.isBlank()) {
                return;
            }
            Deque<AgentMemory> bucket = buckets.get(key(userId, botId, conversationId));
            if (bucket == null) {
                return;
            }
            synchronized (bucket) {
                bucket.removeIf(memory -> memoryId.equals(memory.memoryId()));
            }
        });
    }

    @Override
    public Mono<Long> size() {
        return Mono.fromSupplier(() -> buckets.values().stream()
                .mapToLong(bucket -> {
                    synchronized (bucket) {
                        return bucket.size();
                    }
                }).sum());
    }

    /** Background TTL cleanup so expired entries do not wait for the next read. */
    @Override
    public Mono<Long> prune() {
        return Mono.fromSupplier(() -> {
            AtomicLong removed = new AtomicLong();
            Iterator<java.util.Map.Entry<String, Deque<AgentMemory>>> iterator =
                    buckets.entrySet().iterator();
            while (iterator.hasNext()) {
                java.util.Map.Entry<String, Deque<AgentMemory>> entry = iterator.next();
                Deque<AgentMemory> bucket = entry.getValue();
                synchronized (bucket) {
                    removed.addAndGet(prune(bucket));
                    if (bucket.isEmpty()) {
                        iterator.remove();
                    }
                }
            }
            return removed.get();
        });
    }

    private Deque<AgentMemory> bucket(String userId, String botId, String conversationId) {
        return buckets.computeIfAbsent(key(userId, botId, conversationId), ignored -> new ArrayDeque<>());
    }

    private int prune(Deque<AgentMemory> bucket) {
        Instant cutoff = Instant.now().minus(ttl);
        int removed = 0;
        while (!bucket.isEmpty()) {
            AgentMemory oldest = bucket.peekFirst();
            Instant timestamp = oldest.lastAccessedAt() != null ? oldest.lastAccessedAt() : oldest.updatedAt();
            if (timestamp == null || timestamp.isAfter(cutoff)) {
                break;
            }
            bucket.removeFirst();
            removed++;
        }
        return removed;
    }

    private static String key(String userId, String botId, String conversationId) {
        return tenantPrefix(userId, botId) + (conversationId == null ? "" : conversationId);
    }

    private static String tenantPrefix(String userId, String botId) {
        return (userId == null ? "" : userId) + "|" + (botId == null ? "" : botId) + "|";
    }
}
