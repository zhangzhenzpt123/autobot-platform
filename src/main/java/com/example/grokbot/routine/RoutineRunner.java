package com.example.grokbot.routine;

import com.example.grokbot.routine.domain.RoutineDefinition;
import reactor.core.publisher.Mono;

/** Turns a triggered routine into a task via the task runtime. */
public interface RoutineRunner {

    Mono<String> run(RoutineDefinition routine, String trigger, String idempotencyKey);
}
