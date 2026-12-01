package com.example.grokbot.routine;

import com.example.grokbot.routine.domain.RoutineDefinition;
import reactor.core.publisher.Mono;

/**
 * Persistent routine scheduler port. Definitions and schedule state live in the database so a
 * JVM restart never loses automations; multi-pod runs are protected by a scheduler lock.
 */
public interface RoutineScheduler {

    Mono<Void> schedule(RoutineDefinition routine);

    Mono<Void> pause(String routineId);

    Mono<Void> resume(String routineId);

    Mono<Void> delete(String routineId);

    /** Recompute next trigger times (called on startup and after definition changes). */
    Mono<Integer> refresh();

    /** Fire all due routines (driven by a polling worker; safe for multiple pods via lock). */
    Mono<Integer> triggerDue(int batchSize);
}
