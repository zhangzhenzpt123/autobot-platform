package com.example.grokbot.routine.repository;

import com.example.grokbot.routine.domain.RoutineRun;
import reactor.core.publisher.Mono;

/**
 * Optional extension of {@link RoutineRunRepository} used to guarantee "trigger once" semantics for
 * a routine occurrence. {@link #reserve(RoutineRun)} persists the run only if no run with the same
 * idempotency key exists yet. Multi pod safe enough for phase 1 (the task runtime additionally
 * de-duplicates with the same idempotency key); swap in a unique index for strict guarantees.
 */
public interface RoutineRunIdempotencyRepository {

    Mono<RoutineRun> findByIdempotencyKey(String idempotencyKey);

    /** @return true when this caller reserved the run, false when it already existed. */
    Mono<Boolean> reserve(RoutineRun run);
}
