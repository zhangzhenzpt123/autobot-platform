package com.example.grokbot.routine.repository;

import com.example.grokbot.common.persistence.Collections;
import com.example.grokbot.infrastructure.persistence.DocumentStore;
import com.example.grokbot.routine.domain.RoutineDefinition;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

/** {@link RoutineRepository} backed by the shared {@link DocumentStore} (collection {@code routines}). */
@Component
public class DocumentRoutineRepository implements RoutineRepository, RoutineMaintenanceRepository {

    private final DocumentStore store;

    public DocumentRoutineRepository(DocumentStore store) {
        this.store = store;
    }

    @Override
    public Mono<RoutineDefinition> save(RoutineDefinition routine) {
        return store.save(Collections.ROUTINES, routine.routineId(), routine);
    }

    @Override
    public Mono<RoutineDefinition> findById(String routineId) {
        return store.findById(Collections.ROUTINES, routineId, RoutineDefinition.class)
                .flatMap(optional -> optional.map(Mono::just).orElseGet(Mono::empty));
    }

    @Override
    public Mono<RoutineDefinition> findById(String userId, String routineId) {
        return findById(routineId)
                .filter(routine -> userId != null && userId.equals(routine.userId()));
    }

    @Override
    public Flux<RoutineDefinition> findByUser(String userId, int limit, int offset) {
        return store.find(Collections.ROUTINES, Map.of("userId", userId), Map.of("createdAt", -1),
                bounded(limit), Math.max(0, offset), RoutineDefinition.class);
    }

    @Override
    public Flux<RoutineDefinition> findDue(Instant now, int limit) {
        Map<String, Object> next = new LinkedHashMap<>();
        next.put("$exists", true);
        next.put("$ne", null);
        next.put("$lte", now);
        Map<String, Object> filter = new LinkedHashMap<>();
        filter.put("enabled", true);
        filter.put("nextTriggerAt", next);
        return store.find(Collections.ROUTINES, filter, Map.of("nextTriggerAt", 1), bounded(limit), 0,
                RoutineDefinition.class);
    }

    @Override
    public Flux<RoutineDefinition> findEnabled(int limit) {
        return store.find(Collections.ROUTINES, Map.of("enabled", true), Map.of("createdAt", 1),
                bounded(limit), 0, RoutineDefinition.class);
    }

    @Override
    public Mono<Boolean> markTriggered(String routineId, Instant lastTriggeredAt, Instant nextTriggerAt,
            Instant now) {
        Map<String, Object> next = new LinkedHashMap<>();
        next.put("$exists", true);
        next.put("$ne", null);
        next.put("$lte", now);
        Map<String, Object> filter = new LinkedHashMap<>();
        filter.put("routineId", routineId);
        filter.put("enabled", true);
        filter.put("nextTriggerAt", next);
        Map<String, Object> set = new LinkedHashMap<>();
        set.put("lastTriggeredAt", lastTriggeredAt);
        set.put("nextTriggerAt", nextTriggerAt);
        set.put("updatedAt", now);
        return store.updateFirst(Collections.ROUTINES, filter, Map.of("$set", set));
    }

    @Override
    public Mono<Boolean> setEnabled(String routineId, boolean enabled, Instant now) {
        Map<String, Object> set = new LinkedHashMap<>();
        set.put("enabled", enabled);
        set.put("updatedAt", now);
        return store.updateFirst(Collections.ROUTINES, Map.of("routineId", routineId),
                Map.of("$set", set));
    }

    @Override
    public Mono<Boolean> deleteById(String routineId) {
        return store.delete(Collections.ROUTINES, Map.of("routineId", routineId))
                .map(deleted -> deleted > 0);
    }

    private static int bounded(int limit) {
        return limit <= 0 ? 100 : Math.min(limit, 1000);
    }
}
