package com.example.grokbot.memory.repository;

import com.example.grokbot.memory.domain.MemoryJob;
import java.time.Instant;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

/**
 * Extended persistence port for the async extraction queue. The shared {@code MemoryJobRepository}
 * contract only exposes save/find/markDone/markFailed; the worker additionally needs an atomic
 * claim (single winner per job), a requeue for retryable failures and a stale-job scan. Kept in
 * this module so the shared contracts stay untouched.
 */
public interface MemoryJobQueue extends MemoryJobRepository {

    String STATUS_PENDING = "PENDING";
    String STATUS_PROCESSING = "PROCESSING";
    String STATUS_DONE = "DONE";
    String STATUS_FAILED = "FAILED";

    /** Atomically moves a PENDING job to PROCESSING; true only for the winning worker. */
    Mono<Boolean> claim(String jobId, Instant now);

    /** Puts a failed attempt back into the queue (retry budget is enforced by the service). */
    Mono<Boolean> requeue(String jobId, String error, Instant now);

    /** Jobs stuck in PROCESSING (worker crash recovery). */
    Flux<MemoryJob> findStaleProcessing(Instant before, int limit);
}
