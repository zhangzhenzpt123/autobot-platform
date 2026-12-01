package com.example.grokbot.routine.repository;

import reactor.core.publisher.Mono;

/**
 * Optional extension of {@link RoutineRepository} for destructive maintenance operations that the
 * shared port does not expose. Implemented by the same document store adapter. When a repository
 * does not implement it, the scheduler falls back to soft deleting (disable + clear next fire time).
 */
public interface RoutineMaintenanceRepository {

    /** Hard delete a routine definition. */
    Mono<Boolean> deleteById(String routineId);
}
