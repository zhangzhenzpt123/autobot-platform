package com.example.grokbot.routine.domain;

import com.example.grokbot.common.enums.TriggerType;
import java.time.Instant;
import java.util.Map;

/** Declarative automation: which skill/workflow runs, and when. */
public record RoutineDefinition(
        String routineId,
        String userId,
        String botId,
        String name,
        String skillId,
        TriggerType triggerType,
        String triggerExpression,
        String timezone,
        Map<String, Object> input,
        boolean enabled,
        Map<String, Object> approvalPolicy,
        String idempotencyKey,
        Instant lastTriggeredAt,
        Instant nextTriggerAt,
        Instant createdAt,
        Instant updatedAt) {

    public RoutineDefinition {
        input = input == null ? Map.of() : Map.copyOf(input);
        approvalPolicy = approvalPolicy == null ? Map.of() : Map.copyOf(approvalPolicy);
        timezone = timezone == null || timezone.isBlank() ? "UTC" : timezone;
    }
}
