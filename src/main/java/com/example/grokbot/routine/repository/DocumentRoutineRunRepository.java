package com.example.grokbot.routine.repository;

import com.example.grokbot.common.persistence.Collections;
import com.example.grokbot.infrastructure.persistence.DocumentStore;
import com.example.grokbot.routine.domain.RoutineRun;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

/**
 * {@link RoutineRunRepository} and {@link RoutineRunIdempotencyRepository} backed by the shared
 * {@link DocumentStore} (collection {@code routine_runs}).
 */
@Component
public class DocumentRoutineRunRepository implements RoutineRunRepository, RoutineRunIdempotencyRepository {

    private final DocumentStore store;

    public DocumentRoutineRunRepository(DocumentStore store) {
        this.store = store;
    }

    @Override
    public Mono<RoutineRun> save(RoutineRun run) {
        return store.save(Collections.ROUTINE_RUNS, run.routineRunId(), run);
    }

    @Override
    public Mono<RoutineRun> findByTaskId(String taskId) {
        if (taskId == null || taskId.isBlank()) {
            return Mono.empty();
        }
        return store.find(Collections.ROUTINE_RUNS, Map.of("taskId", taskId),
                Map.of("startedAt", -1), 1, 0, RoutineRun.class).next();
    }

    @Override
    public Flux<RoutineRun> findByRoutine(String routineId, int limit) {
        return store.find(Collections.ROUTINE_RUNS, Map.of("routineId", routineId),
                Map.of("startedAt", -1), limit <= 0 ? 50 : Math.min(limit, 500), 0, RoutineRun.class);
    }

    @Override
    public Mono<Boolean> markCompleted(String routineRunId, String status, String taskId, String error,
            Instant now) {
        Map<String, Object> set = new LinkedHashMap<>();
        set.put("status", status);
        set.put("error", error);
        set.put("finishedAt", now);
        if (taskId != null && !taskId.isBlank()) {
            set.put("taskId", taskId);
        }
        return store.updateFirst(Collections.ROUTINE_RUNS, Map.of("routineRunId", routineRunId),
                Map.of("$set", set));
    }

    @Override
    public Mono<RoutineRun> findByIdempotencyKey(String idempotencyKey) {
        if (idempotencyKey == null || idempotencyKey.isBlank()) {
            return Mono.empty();
        }
        return store.find(Collections.ROUTINE_RUNS, Map.of("idempotencyKey", idempotencyKey),
                Map.of("startedAt", -1), 1, 0, RoutineRun.class).next();
    }

    @Override
    public Mono<Boolean> reserve(RoutineRun run) {
        return store.exists(Collections.ROUTINE_RUNS, Map.of("idempotencyKey", run.idempotencyKey()))
                .flatMap(exists -> Boolean.TRUE.equals(exists)
                        ? Mono.just(false)
                        : save(run).map(saved -> true));
    }
}
