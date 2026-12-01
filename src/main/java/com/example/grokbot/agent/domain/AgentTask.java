package com.example.grokbot.agent.domain;

import com.example.grokbot.common.enums.TaskPriority;
import com.example.grokbot.common.enums.TaskStatus;
import java.time.Instant;
import java.util.Map;

/**
 * A unit of work owned by the task runtime. Task state is durable and recoverable: agent
 * instances are disposable, task/run state is not.
 */
public record AgentTask(
        String taskId,
        String parentTaskId,
        String userId,
        String botId,
        String agentId,
        String conversationId,
        String goal,
        TaskStatus status,
        TaskPriority priority,
        Map<String, Object> context,
        String resultSummary,
        String error,
        int attempts,
        int maxAttempts,
        String leaseOwner,
        Instant leaseExpiresAt,
        String idempotencyKey,
        String framework,
        Instant createdAt,
        Instant updatedAt,
        Instant startedAt,
        Instant finishedAt) {

    public AgentTask {
        context = context == null ? Map.of() : Map.copyOf(context);
        priority = priority == null ? TaskPriority.NORMAL : priority;
    }

    public boolean isRoot() {
        return parentTaskId == null || parentTaskId.isBlank();
    }
}
