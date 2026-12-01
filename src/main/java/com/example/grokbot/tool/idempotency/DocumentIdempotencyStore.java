package com.example.grokbot.tool.idempotency;

import com.example.grokbot.common.persistence.Collections;
import com.example.grokbot.infrastructure.persistence.DocumentStore;
import com.example.grokbot.tool.domain.ToolExecutionResult;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;

/**
 * Idempotency store backed by the shared document store (collection {@code idempotency_keys}).
 *
 * <p>Insert-if-absent is emulated with a per key in-process lock plus a conditional single document
 * update on the unique {@code _id}; this is atomic for one pod (phase 1/2). A multi-pod deployment
 * must add a unique index/insertOnce primitive to {@code DocumentStore} (reported as an interface
 * gap) because {@code save} is an upsert-replace operation.</p>
 */
@Component
public class DocumentIdempotencyStore implements IdempotencyStore {

    private static final Logger log = LoggerFactory.getLogger(DocumentIdempotencyStore.class);
    private static final String COLLECTION = Collections.IDEMPOTENCY_KEYS;

    private final DocumentStore store;
    private final ConcurrentHashMap<String, Object> locks = new ConcurrentHashMap<>();

    public DocumentIdempotencyStore(DocumentStore store) {
        this.store = store;
    }

    @Override
    public Mono<Optional<IdempotentRecord>> find(String userId, String idempotencyKey) {
        return Mono.fromCallable(() -> findBlocking(userId, idempotencyKey))
                .subscribeOn(Schedulers.boundedElastic());
    }

    @Override
    public Mono<Boolean> claim(IdempotentRecord record) {
        return Mono.fromCallable(() -> claimBlocking(record))
                .subscribeOn(Schedulers.boundedElastic());
    }

    @Override
    public Mono<Void> complete(String userId, String idempotencyKey, ToolExecutionResult result) {
        Map<String, Object> update = new LinkedHashMap<>();
        update.put("$set", Map.of(
                "status", STATUS_COMPLETED,
                "result", result,
                "updatedAt", Instant.now()));
        return store.updateFirst(COLLECTION, Map.of("_id", documentId(userId, idempotencyKey)), update)
                .subscribeOn(Schedulers.boundedElastic())
                .then();
    }

    @Override
    public Mono<Void> release(String userId, String idempotencyKey) {
        return store.delete(COLLECTION, Map.of("_id", documentId(userId, idempotencyKey)))
                .subscribeOn(Schedulers.boundedElastic())
                .then();
    }

    private Optional<IdempotentRecord> findBlocking(String userId, String idempotencyKey) {
        String id = documentId(userId, idempotencyKey);
        Optional<IdempotentRecord> found = store.findById(COLLECTION, id, IdempotentRecord.class)
                .toFuture().join();
        if (found.isEmpty()) {
            return Optional.empty();
        }
        IdempotentRecord record = found.get();
        if (record.expiresAt() != null && !record.expiresAt().isAfter(Instant.now())) {
            store.delete(COLLECTION, Map.of("_id", id)).toFuture().join();
            return Optional.empty();
        }
        return found;
    }

    private boolean claimBlocking(IdempotentRecord record) {
        String id = documentId(record.userId(), record.idempotencyKey());
        Object lock = locks.computeIfAbsent(id, key -> new Object());
        synchronized (lock) {
            try {
                Optional<IdempotentRecord> existing = store.findById(COLLECTION, id, IdempotentRecord.class)
                        .toFuture().join();
                if (existing.isPresent()) {
                    IdempotentRecord current = existing.get();
                    boolean active = current.expiresAt() == null
                            || current.expiresAt().isAfter(Instant.now());
                    if (active) {
                        return false;
                    }
                    store.delete(COLLECTION, Map.of("_id", id)).toFuture().join();
                }
                store.save(COLLECTION, id, record).toFuture().join();
                Boolean updated = store.updateFirst(COLLECTION,
                        Map.of("_id", id, "status", STATUS_IN_PROGRESS, "toolId", record.toolId()),
                        Map.of("$set", Map.of("status", STATUS_IN_PROGRESS))).toFuture().join();
                return Boolean.TRUE.equals(updated);
            } catch (RuntimeException error) {
                log.warn("Idempotency claim failed for key {}: {}", id, error.toString());
                throw error;
            } finally {
                locks.remove(id, lock);
            }
        }
    }

    private static String documentId(String userId, String idempotencyKey) {
        String tenant = userId == null || userId.isBlank() ? "anonymous" : userId;
        return tenant + ":" + (idempotencyKey == null ? "" : idempotencyKey);
    }
}
