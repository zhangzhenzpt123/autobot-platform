package com.example.grokbot.interfaces.http.dto;

import java.util.Map;

/** HTTP request to submit a task directly to a bot. */
public record SubmitTaskRequest(
        String goal,
        String priority,
        String framework,
        String conversationId,
        String parentTaskId,
        String idempotencyKey,
        Map<String, Object> context,
        String reasoningEffort) {

    public SubmitTaskRequest(String goal, String priority, String framework, String conversationId,
            String parentTaskId, String idempotencyKey, Map<String, Object> context) {
        this(goal, priority, framework, conversationId, parentTaskId, idempotencyKey, context,
                null);
    }
}
