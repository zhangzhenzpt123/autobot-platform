package com.example.grokbot.memory.repository;

import com.example.grokbot.memory.domain.MemoryJob;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

/** Persistence port for async memory extraction jobs. */
public interface MemoryJobRepository {

    Mono<MemoryJob> save(MemoryJob job);

    Mono<MemoryJob> findById(String jobId);

    Flux<MemoryJob> findPending(int limit);

    Mono<Boolean> markDone(String jobId, java.util.List<String> memoryIds, java.time.Instant now);

    Mono<Boolean> markFailed(String jobId, String error, java.time.Instant now);
}
