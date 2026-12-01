package com.example.grokbot.agent.domain;

import com.example.grokbot.common.enums.RunStatus;
import java.time.Instant;
import java.util.Map;

/** A single execution attempt of a task. A task owns many runs. */
public record AgentRun(
        String runId,
        String taskId,
        String agentId,
        String botId,
        String userId,
        RunStatus status,
        String framework,
        int attempt,
        String output,
        String error,
        Map<String, Object> usage,
        Map<String, Object> checkpoint,
        Instant startedAt,
        Instant finishedAt) {

    public AgentRun {
        usage = usage == null ? Map.of() : Map.copyOf(usage);
        checkpoint = checkpoint == null ? Map.of() : Map.copyOf(checkpoint);
    }
}
