package com.example.grokbot.routine;

import com.example.grokbot.routine.domain.RoutineDefinition;
import java.time.Instant;
import java.util.Map;

/** Computes next fire times and validates trigger expressions (CRON, INTERVAL, WEBHOOK, EVENT). */
public interface TriggerEngine {

    /** @return next fire time or null for event/webhook driven routines. */
    Instant nextFireTime(RoutineDefinition routine, Instant after);

    boolean isValid(RoutineDefinition routine);

    /** Test whether an incoming event matches an EVENT routine. */
    boolean matchesEvent(RoutineDefinition routine, Map<String, Object> event);

    /** Stable idempotency key for a trigger occurrence. */
    String idempotencyKey(RoutineDefinition routine, Instant scheduledAt);
}
