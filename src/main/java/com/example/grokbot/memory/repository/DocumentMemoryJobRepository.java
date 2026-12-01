package com.example.grokbot.memory.repository;

import com.example.grokbot.common.persistence.Collections;
import com.example.grokbot.infrastructure.persistence.DocumentStore;
import com.example.grokbot.memory.domain.MemoryJob;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

/**
 * Durable {@link MemoryJobQueue} adapter (collection {@code memory_jobs}). Status transitions use
 * conditional single document updates so only one worker can claim a job.
 */
@Component
public class DocumentMemoryJobRepository implements MemoryJobQueue {

    private static final String COLLECTION = Collections.MEMORY_JOBS;

    private final DocumentStore store;

    public DocumentMemoryJobRepository(DocumentStore store) {
        this.store = store;
    }

    @Override
    public Mono<MemoryJob> save(MemoryJob job) {
        if (job == null || job.jobId() == null || job.jobId().isBlank()) {
            return Mono.error(new IllegalArgumentException("jobId is required"));
        }
        return store.save(COLLECTION, job.jobId(), job);
    }

    @Override
    public Mono<MemoryJob> findById(String jobId) {
        if (jobId == null || jobId.isBlank()) {
            return Mono.empty();
        }
        return store.findById(COLLECTION, jobId, MemoryJob.class)
                .flatMap(found -> found.map(Mono::just).orElseGet(Mono::empty));
    }

    @Override
    public Flux<MemoryJob> findPending(int limit) {
        return store.find(COLLECTION, Map.of("status", STATUS_PENDING), Map.of("createdAt", 1), limit, 0,
                MemoryJob.class);
    }

    @Override
    public Mono<Boolean> claim(String jobId, Instant now) {
        Map<String, Object> update = new LinkedHashMap<>();
        update.put("$set", Map.of("status", STATUS_PROCESSING, "updatedAt", now == null ? Instant.now() : now));
        return store.updateFirst(COLLECTION, Map.of("_id", jobId, "status", STATUS_PENDING), update);
    }

    @Override
    public Mono<Boolean> markDone(String jobId, List<String> memoryIds, Instant now) {
        Map<String, Object> update = new LinkedHashMap<>();
        update.put("$set", Map.of(
                "status", STATUS_DONE,
                "extractedMemoryIds", memoryIds == null ? List.of() : memoryIds,
                "updatedAt", now == null ? Instant.now() : now));
        update.put("$unset", Map.of("error", ""));
        return store.updateFirst(COLLECTION, Map.of("_id", jobId), update);
    }

    @Override
    public Mono<Boolean> markFailed(String jobId, String error, Instant now) {
        Map<String, Object> update = new LinkedHashMap<>();
        update.put("$set", Map.of(
                "status", STATUS_FAILED,
                "error", error == null ? "" : error,
                "updatedAt", now == null ? Instant.now() : now));
        update.put("$inc", Map.of("attempts", 1));
        return store.updateFirst(COLLECTION, Map.of("_id", jobId), update);
    }

    @Override
    public Mono<Boolean> requeue(String jobId, String error, Instant now) {
        Map<String, Object> update = new LinkedHashMap<>();
        update.put("$set", Map.of(
                "status", STATUS_PENDING,
                "error", error == null ? "" : error,
                "updatedAt", now == null ? Instant.now() : now));
        update.put("$inc", Map.of("attempts", 1));
        return store.updateFirst(COLLECTION, Map.of("_id", jobId), update);
    }

    @Override
    public Flux<MemoryJob> findStaleProcessing(Instant before, int limit) {
        Map<String, Object> filter = Map.of(
                "status", STATUS_PROCESSING,
                "updatedAt", Map.of("$lt", before == null ? Instant.now() : before));
        return store.find(COLLECTION, filter, Map.of("updatedAt", 1), limit, 0, MemoryJob.class);
    }
}
