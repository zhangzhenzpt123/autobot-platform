package com.example.grokbot.routine.repository;

import com.example.grokbot.routine.domain.RoutineRun;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

/** Persistence port for routine executions. */
public interface RoutineRunRepository {

    Mono<RoutineRun> save(RoutineRun run);

    Mono<RoutineRun> findByTaskId(String taskId);

    Flux<RoutineRun> findByRoutine(String routineId, int limit);

    Mono<Boolean> markCompleted(String routineRunId, String status, String taskId, String error, java.time.Instant now);
}
