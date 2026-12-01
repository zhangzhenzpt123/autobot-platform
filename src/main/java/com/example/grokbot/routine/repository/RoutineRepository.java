package com.example.grokbot.routine.repository;

import com.example.grokbot.routine.domain.RoutineDefinition;
import java.time.Instant;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

/** Persistence port for routines. */
public interface RoutineRepository {

    Mono<RoutineDefinition> save(RoutineDefinition routine);

    Mono<RoutineDefinition> findById(String routineId);

    Mono<RoutineDefinition> findById(String userId, String routineId);

    Flux<RoutineDefinition> findByUser(String userId, int limit, int offset);

    Flux<RoutineDefinition> findDue(Instant now, int limit);

    Flux<RoutineDefinition> findEnabled(int limit);

    Mono<Boolean> markTriggered(String routineId, Instant lastTriggeredAt, Instant nextTriggerAt, Instant now);

    Mono<Boolean> setEnabled(String routineId, boolean enabled, Instant now);
}
