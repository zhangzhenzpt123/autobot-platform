package com.example.grokbot.interfaces.http.dto;

import java.util.Map;

/** HTTP request to create a routine. */
public record CreateRoutineRequest(
        String name,
        String botId,
        String skillId,
        String triggerType,
        String triggerExpression,
        String timezone,
        Map<String, Object> input,
        Boolean enabled,
        Map<String, Object> approvalPolicy) {
}
