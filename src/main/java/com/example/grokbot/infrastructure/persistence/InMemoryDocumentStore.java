package com.example.grokbot.infrastructure.persistence;

import com.example.grokbot.common.util.JsonUtils;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

/**
 * Single node document store used as the default persistence (and by every test). Atomic
 * semantics are guaranteed by per collection locking so CAS based task claiming is safe.
 */
public class InMemoryDocumentStore implements DocumentStore {

    private final ConcurrentHashMap<String, ConcurrentHashMap<String, ObjectNode>> collections =
            new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, AtomicLong> counters = new ConcurrentHashMap<>();

    private ConcurrentHashMap<String, ObjectNode> collection(String name) {
        return collections.computeIfAbsent(name, key -> new ConcurrentHashMap<>());
    }

    @Override
    public <T> Mono<T> save(String collection, String id, T document) {
        ObjectNode node = JsonUtils.objectNode(document);
        node.put("_id", id);
        collection(collection).put(id, node);
        return Mono.just(JsonUtils.convert(node, (Class<T>) document.getClass()));
    }

    @Override
    public <T> Mono<Optional<T>> findById(String collection, String id, Class<T> type) {
        return Mono.fromSupplier(() -> {
            ObjectNode node = collection(collection).get(id);
            return node == null ? Optional.empty()
                    : Optional.of(JsonUtils.convert(node.deepCopy(), type));
        });
    }

    @Override
    public <T> Flux<T> find(String collection, Map<String, Object> filter, Map<String, Object> sort,
            int limit, int offset, Class<T> type) {
        return Flux.fromIterable(matching(collection, filter, sort, limit, offset, type));
    }

    private <T> List<T> matching(String collection, Map<String, Object> filter,
            Map<String, Object> sort, int limit, int offset, Class<T> type) {
        List<ObjectNode> nodes = new ArrayList<>();
        for (ObjectNode node : collection(collection).values()) {
            if (QuerySupport.matches(node, filter)) {
                nodes.add(node.deepCopy());
            }
        }
        if (sort != null && !sort.isEmpty()) {
            Comparator<ObjectNode> comparator = null;
            for (Map.Entry<String, Object> entry : sort.entrySet()) {
                int direction = ((Number) entry.getValue()).intValue() < 0 ? -1 : 1;
                Comparator<ObjectNode> fieldComparator = (left, right) -> compareSortValues(
                        readSortValue(left, entry.getKey()),
                        readSortValue(right, entry.getKey()));
                if (direction < 0) {
                    fieldComparator = fieldComparator.reversed();
                }
                comparator = comparator == null ? fieldComparator : comparator.thenComparing(fieldComparator);
            }
            nodes.sort(comparator);
        }
        int from = Math.max(0, offset);
        int to = limit <= 0 ? nodes.size() : Math.min(nodes.size(), from + limit);
        List<T> result = new ArrayList<>();
        for (int i = from; i < to && i < nodes.size(); i++) {
            result.add(JsonUtils.convert(nodes.get(i), type));
        }
        return result;
    }

    private int compareSortValues(Object left, Object right) {
        if (left == null && right == null) {
            return 0;
        }
        if (left == null) {
            return -1;
        }
        if (right == null) {
            return 1;
        }
        if (left instanceof Number leftNumber && right instanceof Number rightNumber) {
            return Double.compare(leftNumber.doubleValue(), rightNumber.doubleValue());
        }
        return String.valueOf(left).compareTo(String.valueOf(right));
    }

    private Object readSortValue(ObjectNode node, String path) {
        var current = node;
        for (String segment : path.split("\\.")) {
            var next = current.get(segment);
            if (next == null) {
                return null;
            }
            if (next.isObject()) {
                current = (ObjectNode) next;
            } else {
                return next.isNumber() ? next.numberValue() : next.asText();
            }
        }
        return null;
    }

    @Override
    public Mono<Long> count(String collection, Map<String, Object> filter) {
        return Mono.fromSupplier(() -> collection(collection).values().stream()
                .filter(node -> QuerySupport.matches(node, filter))
                .count());
    }

    @Override
    public Mono<Boolean> updateFirst(String collection, Map<String, Object> filter, Map<String, Object> update) {
        return Mono.fromSupplier(() -> {
            ConcurrentHashMap<String, ObjectNode> map = collection(collection);
            synchronized (map) {
                for (Map.Entry<String, ObjectNode> entry : map.entrySet()) {
                    if (QuerySupport.matches(entry.getValue(), filter)) {
                        ObjectNode updated = entry.getValue().deepCopy();
                        QuerySupport.applyUpdate(updated, update);
                        map.put(entry.getKey(), updated);
                        return true;
                    }
                }
            }
            return false;
        });
    }

    @Override
    public Mono<Long> updateMany(String collection, Map<String, Object> filter, Map<String, Object> update) {
        return Mono.fromSupplier(() -> {
            long updated = 0;
            ConcurrentHashMap<String, ObjectNode> map = collection(collection);
            synchronized (map) {
                for (Map.Entry<String, ObjectNode> entry : map.entrySet()) {
                    if (QuerySupport.matches(entry.getValue(), filter)) {
                        ObjectNode node = entry.getValue().deepCopy();
                        QuerySupport.applyUpdate(node, update);
                        map.put(entry.getKey(), node);
                        updated++;
                    }
                }
            }
            return updated;
        });
    }

    @Override
    public Mono<Long> delete(String collection, Map<String, Object> filter) {
        return Mono.fromSupplier(() -> {
            long removed = 0;
            ConcurrentHashMap<String, ObjectNode> map = collection(collection);
            synchronized (map) {
                var iterator = map.entrySet().iterator();
                while (iterator.hasNext()) {
                    var entry = iterator.next();
                    if (QuerySupport.matches(entry.getValue(), filter)) {
                        iterator.remove();
                        removed++;
                    }
                }
            }
            return removed;
        });
    }

    @Override
    public Mono<Boolean> exists(String collection, Map<String, Object> filter) {
        return count(collection, filter).map(count -> count > 0);
    }

    @Override
    public Mono<Long> nextSequence(String counter) {
        return Mono.fromSupplier(() -> counters.computeIfAbsent(counter, key -> new AtomicLong()).incrementAndGet());
    }
}
