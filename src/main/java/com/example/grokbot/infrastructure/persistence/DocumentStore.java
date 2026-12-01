package com.example.grokbot.infrastructure.persistence;

import java.util.Map;
import java.util.Optional;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

/**
 * Minimal document store abstraction shared by the in-memory (phase 1 / tests) and MongoDB
 * (phase 2+) adapters. Documents are stored as JSON-like maps, filters use a supported subset of
 * MongoDB query operators, and updates use MongoDB update operators.
 */
public interface DocumentStore {

    <T> Mono<T> save(String collection, String id, T document);

    <T> Mono<Optional<T>> findById(String collection, String id, Class<T> type);

    <T> Flux<T> find(String collection, Map<String, Object> filter, Map<String, Object> sort,
            int limit, int offset, Class<T> type);

    Mono<Long> count(String collection, Map<String, Object> filter);

    Mono<Boolean> updateFirst(String collection, Map<String, Object> filter, Map<String, Object> update);

    Mono<Long> updateMany(String collection, Map<String, Object> filter, Map<String, Object> update);

    Mono<Long> delete(String collection, Map<String, Object> filter);

    Mono<Boolean> exists(String collection, Map<String, Object> filter);

    /** Atomically increment and return a named counter (used for platform event sequence). */
    Mono<Long> nextSequence(String counter);

    static Map<String, Object> filter(String field, Object value) {
        return Map.of(field, value);
    }
}
