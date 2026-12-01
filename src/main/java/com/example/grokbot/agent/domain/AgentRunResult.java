package com.example.grokbot.agent.domain;

import com.example.grokbot.common.enums.RunStatus;
import java.time.Instant;
import java.util.Map;

/** Terminal result of a single agent run. */
public record AgentRunResult(
        String runId,
        String taskId,
        RunStatus status,
        String output,
        String error,
        String framework,
        Map<String, Object> usage,
        Instant finishedAt) {

    public AgentRunResult {
        usage = usage == null ? Map.of() : Map.copyOf(usage);
    }

    public boolean succeeded() {
        return status == RunStatus.COMPLETED;
    }
}
