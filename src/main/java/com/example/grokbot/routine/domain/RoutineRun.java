package com.example.grokbot.routine.domain;

import java.time.Instant;
import java.util.Map;

/** One triggered execution of a routine. */
public record RoutineRun(
        String routineRunId,
        String routineId,
        String userId,
        String botId,
        String trigger,
        String idempotencyKey,
        String taskId,
        String status,
        String error,
        Map<String, Object> input,
        Instant startedAt,
        Instant finishedAt) {

    public RoutineRun {
        input = input == null ? Map.of() : Map.copyOf(input);
    }
}
