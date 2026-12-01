package com.example.grokbot.memory.repository;

import com.example.grokbot.common.enums.MemoryLayer;
import com.example.grokbot.memory.domain.AgentMemory;
import com.example.grokbot.memory.domain.MemoryQuery;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

/** Persistence port for long term memories. */
public interface MemoryRepository {

    Mono<AgentMemory> save(AgentMemory memory);

    Mono<AgentMemory> findById(String memoryId);

    Flux<AgentMemory> find(MemoryQuery query, int limit);

    default Flux<AgentMemory> findByScope(String userId, String botId, int limit) {
        return findByScope(userId, botId, limit, 0);
    }

    Flux<AgentMemory> findByScope(String userId, String botId, int limit, int offset);

    /** Exact duplicate lookup used for merge-on-write (L1 is also conversation scoped). */
    Mono<AgentMemory> findByContentHash(String userId, String botId, MemoryLayer layer,
            String conversationId, String contentHash);

    Mono<Long> deleteByScope(String userId, String botId, String projectId);

    /** Tenant scoped single-memory delete. */
    Mono<Boolean> deleteById(String userId, String memoryId);

    Mono<Boolean> touch(String memoryId, java.time.Instant now);
}
