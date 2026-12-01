package com.example.grokbot.memory.embedding;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

/**
 * Thread safe in-memory cosine vector index used in phase 1 and by every test. Filters support
 * metadata equality on scalar values (tenant id, bot id, memory type, ...), which is exactly the
 * subset the memory engine needs.
 */
public final class InMemoryVectorStore implements VectorStore {

    private final ConcurrentHashMap<String, VectorRecord> records = new ConcurrentHashMap<>();

    @Override
    public Mono<Void> upsert(VectorRecord record) {
        if (record == null || record.id() == null || record.id().isBlank()) {
            return Mono.error(new IllegalArgumentException("Vector record id is required"));
        }
        records.put(record.id(), record);
        return Mono.empty();
    }

    @Override
    public Flux<VectorMatch> search(float[] query, int topK, Map<String, Object> filter) {
        return Flux.defer(() -> {
            if (query == null || query.length == 0) {
                return Flux.empty();
            }
            List<VectorMatch> matches = new ArrayList<>();
            for (VectorRecord record : records.values()) {
                if (!matchesFilter(record.metadata(), filter)) {
                    continue;
                }
                matches.add(new VectorMatch(record.id(), cosine(query, record.vector()), record.metadata()));
            }
            matches.sort(Comparator.comparingDouble(VectorMatch::score).reversed()
                    .thenComparing(VectorMatch::id));
            int limit = topK <= 0 ? 10 : topK;
            return Flux.fromIterable(matches.size() > limit ? matches.subList(0, limit) : matches);
        });
    }

    @Override
    public Mono<Void> deleteByFilter(Map<String, Object> filter) {
        return Mono.fromRunnable(() -> records.entrySet().removeIf(entry -> matchesFilter(entry.getValue().metadata(), filter)));
    }

    @Override
    public Mono<Long> count() {
        return Mono.fromSupplier(() -> (long) records.size());
    }

    /** Visible for tests: exact stored record count without reactive plumbing. */
    public int size() {
        return records.size();
    }

    private static boolean matchesFilter(Map<String, Object> metadata, Map<String, Object> filter) {
        if (filter == null || filter.isEmpty()) {
            return true;
        }
        for (Map.Entry<String, Object> entry : filter.entrySet()) {
            Object expected = entry.getValue();
            Object actual = metadata.get(entry.getKey());
            if (!sameValue(actual, expected)) {
                return false;
            }
        }
        return true;
    }

    private static boolean sameValue(Object actual, Object expected) {
        if (expected == null) {
            return actual == null;
        }
        if (actual == null) {
            return false;
        }
        if (actual instanceof Number left && expected instanceof Number right) {
            return Double.compare(left.doubleValue(), right.doubleValue()) == 0;
        }
        if (actual instanceof Enum<?> enumValue) {
            return Objects.equals(enumValue.name(), String.valueOf(expected))
                    || Objects.equals(enumValue.toString(), String.valueOf(expected));
        }
        return Objects.equals(String.valueOf(actual), String.valueOf(expected));
    }

    static double cosine(float[] left, float[] right) {
        if (left == null || right == null || left.length == 0 || right.length == 0) {
            return 0.0;
        }
        int length = Math.min(left.length, right.length);
        double dot = 0.0;
        double leftNorm = 0.0;
        double rightNorm = 0.0;
        for (int i = 0; i < length; i++) {
            dot += (double) left[i] * right[i];
            leftNorm += (double) left[i] * left[i];
            rightNorm += (double) right[i] * right[i];
        }
        if (leftNorm <= 0.0 || rightNorm <= 0.0) {
            return 0.0;
        }
        return dot / (Math.sqrt(leftNorm) * Math.sqrt(rightNorm));
    }
}
