package com.example.grokbot.task.repository;

import com.example.grokbot.agent.domain.AgentRun;
import com.example.grokbot.agent.domain.AgentTask;
import com.example.grokbot.agent.domain.RunCheckpoint;
import com.example.grokbot.common.enums.RunStatus;
import com.example.grokbot.common.enums.TaskPriority;
import com.example.grokbot.common.enums.TaskStatus;
import com.example.grokbot.common.util.JsonUtils;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Document mapping between the domain records and the JSON-like documents stored through
 * {@link com.example.grokbot.infrastructure.persistence.DocumentStore}.
 *
 * <p>Timestamps are persisted as epoch milliseconds so that range filters ({@code $lt}, {@code $gt})
 * and sorting behave identically in the in-memory and MongoDB adapters. The public fields keep the
 * record names to make the persisted documents self describing.
 */
final class TaskDocuments {

    private TaskDocuments() {
    }

    static Map<String, Object> task(AgentTask task) {
        Map<String, Object> doc = new LinkedHashMap<>();
        doc.put("taskId", task.taskId());
        doc.put("parentTaskId", task.parentTaskId());
        doc.put("userId", task.userId());
        doc.put("botId", task.botId());
        doc.put("agentId", task.agentId());
        doc.put("conversationId", task.conversationId());
        doc.put("goal", task.goal());
        doc.put("status", task.status() == null ? null : task.status().name());
        TaskPriority priority = task.priority() == null ? TaskPriority.NORMAL : task.priority();
        doc.put("priority", priority.name());
        // Zero padded string: the shared in-memory adapter stringifies sort values, MongoDB sorts
        // strings lexicographically too, so both adapters honour priority order consistently.
        doc.put("priorityWeight", String.format("%02d", priority.weight()));
        doc.put("context", task.context());
        doc.put("resultSummary", task.resultSummary());
        doc.put("error", task.error());
        doc.put("attempts", task.attempts());
        doc.put("maxAttempts", task.maxAttempts());
        doc.put("leaseOwner", task.leaseOwner());
        doc.put("leaseExpiresAt", millis(task.leaseExpiresAt()));
        doc.put("idempotencyKey", task.idempotencyKey());
        doc.put("framework", task.framework());
        doc.put("createdAt", millis(task.createdAt()));
        doc.put("updatedAt", millis(task.updatedAt()));
        doc.put("startedAt", millis(task.startedAt()));
        doc.put("finishedAt", millis(task.finishedAt()));
        return doc;
    }

    static AgentTask task(Map<?, ?> doc) {
        return new AgentTask(
                text(doc, "taskId"),
                text(doc, "parentTaskId"),
                text(doc, "userId"),
                text(doc, "botId"),
                text(doc, "agentId"),
                text(doc, "conversationId"),
                text(doc, "goal"),
                enumValue(TaskStatus.class, text(doc, "status"), TaskStatus.CREATED),
                enumValue(TaskPriority.class, text(doc, "priority"), TaskPriority.NORMAL),
                context(doc.get("context")),
                text(doc, "resultSummary"),
                text(doc, "error"),
                integer(doc, "attempts"),
                integer(doc, "maxAttempts"),
                text(doc, "leaseOwner"),
                instant(doc.get("leaseExpiresAt")),
                text(doc, "idempotencyKey"),
                text(doc, "framework"),
                instant(doc.get("createdAt")),
                instant(doc.get("updatedAt")),
                instant(doc.get("startedAt")),
                instant(doc.get("finishedAt")));
    }

    static Map<String, Object> run(AgentRun run) {
        Map<String, Object> doc = new LinkedHashMap<>();
        doc.put("runId", run.runId());
        doc.put("taskId", run.taskId());
        doc.put("agentId", run.agentId());
        doc.put("botId", run.botId());
        doc.put("userId", run.userId());
        doc.put("status", run.status() == null ? null : run.status().name());
        doc.put("framework", run.framework());
        doc.put("attempt", run.attempt());
        doc.put("output", run.output());
        doc.put("error", run.error());
        doc.put("usage", run.usage());
        doc.put("checkpoint", run.checkpoint());
        doc.put("startedAt", millis(run.startedAt()));
        doc.put("finishedAt", millis(run.finishedAt()));
        return doc;
    }

    static AgentRun run(Map<?, ?> doc) {
        return new AgentRun(
                text(doc, "runId"),
                text(doc, "taskId"),
                text(doc, "agentId"),
                text(doc, "botId"),
                text(doc, "userId"),
                enumValue(RunStatus.class, text(doc, "status"), RunStatus.CREATED),
                text(doc, "framework"),
                integer(doc, "attempt"),
                text(doc, "output"),
                text(doc, "error"),
                context(doc.get("usage")),
                context(doc.get("checkpoint")),
                instant(doc.get("startedAt")),
                instant(doc.get("finishedAt")));
    }

    static Map<String, Object> checkpoint(RunCheckpoint checkpoint) {
        Map<String, Object> doc = new LinkedHashMap<>();
        doc.put("checkpointId", checkpoint.checkpointId());
        doc.put("taskId", checkpoint.taskId());
        doc.put("runId", checkpoint.runId());
        doc.put("stepIndex", checkpoint.stepIndex());
        doc.put("completedSteps", checkpoint.completedSteps());
        doc.put("pendingToolCallId", checkpoint.pendingToolCallId());
        doc.put("pendingApprovalId", checkpoint.pendingApprovalId());
        doc.put("state", checkpoint.state());
        doc.put("createdAt", millis(checkpoint.createdAt()));
        doc.put("updatedAt", millis(checkpoint.updatedAt()));
        return doc;
    }

    static RunCheckpoint checkpoint(Map<?, ?> doc) {
        return new RunCheckpoint(
                text(doc, "checkpointId"),
                text(doc, "taskId"),
                text(doc, "runId"),
                integer(doc, "stepIndex"),
                stringList(doc.get("completedSteps")),
                text(doc, "pendingToolCallId"),
                text(doc, "pendingApprovalId"),
                context(doc.get("state")),
                instant(doc.get("createdAt")),
                instant(doc.get("updatedAt")));
    }

    static Long millis(Instant instant) {
        return instant == null ? null : instant.toEpochMilli();
    }

    static Instant instant(Object value) {
        if (value == null) {
            return null;
        }
        if (value instanceof Instant instant) {
            return instant;
        }
        if (value instanceof Number number) {
            return Instant.ofEpochMilli(number.longValue());
        }
        String text = String.valueOf(value);
        if (text.isBlank() || "null".equals(text)) {
            return null;
        }
        try {
            return Instant.parse(text);
        } catch (RuntimeException ignored) {
            return null;
        }
    }

    static String text(Map<?, ?> doc, String key) {
        Object value = doc.get(key);
        return value == null ? null : String.valueOf(value);
    }

    static int integer(Map<?, ?> doc, String key) {
        Object value = doc.get(key);
        if (value instanceof Number number) {
            return number.intValue();
        }
        if (value == null) {
            return 0;
        }
        try {
            return Integer.parseInt(String.valueOf(value));
        } catch (NumberFormatException ignored) {
            return 0;
        }
    }

    @SuppressWarnings("unchecked")
    static Map<String, Object> context(Object value) {
        if (value == null) {
            return Map.of();
        }
        if (value instanceof Map<?, ?> map) {
            return (Map<String, Object>) map;
        }
        return JsonUtils.convert(value, Map.class);
    }

    @SuppressWarnings("unchecked")
    static List<String> stringList(Object value) {
        if (value == null) {
            return List.of();
        }
        if (value instanceof List<?> list) {
            List<String> result = new ArrayList<>(list.size());
            for (Object item : list) {
                result.add(item == null ? null : String.valueOf(item));
            }
            return result;
        }
        return List.of();
    }

    private static <E extends Enum<E>> E enumValue(Class<E> type, String value, E fallback) {
        if (value == null || value.isBlank()) {
            return fallback;
        }
        try {
            return Enum.valueOf(type, value);
        } catch (IllegalArgumentException ignored) {
            return fallback;
        }
    }
}