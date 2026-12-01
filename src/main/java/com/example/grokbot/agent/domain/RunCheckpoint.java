package com.example.grokbot.agent.domain;

import java.time.Instant;
import java.util.List;
import java.util.Map;

/**
 * Durable checkpoint of a run. Recovery restarts from the last completed step instead of
 * replaying the whole prompt (external side effects are protected by idempotency keys).
 */
public record RunCheckpoint(
        String checkpointId,
        String taskId,
        String runId,
        int stepIndex,
        List<String> completedSteps,
        String pendingToolCallId,
        String pendingApprovalId,
        Map<String, Object> state,
        Instant createdAt,
        Instant updatedAt) {

    public RunCheckpoint {
        completedSteps = completedSteps == null ? List.of() : List.copyOf(completedSteps);
        state = state == null ? Map.of() : Map.copyOf(state);
    }
}
