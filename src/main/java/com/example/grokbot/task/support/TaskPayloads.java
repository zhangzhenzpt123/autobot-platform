package com.example.grokbot.task.support;

import com.example.grokbot.agent.domain.AgentTask;
import com.example.grokbot.agent.domain.RunCheckpoint;
import com.example.grokbot.common.util.Texts;
import com.example.grokbot.event.EventPayloadKeys;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Builds the canonical {@code PlatformEvent} payloads of the task runtime.
 *
 * <p>Payload keys are part of the public API (chat replies, memory extraction and routines consume
 * them), therefore all task events are built here instead of being assembled ad hoc.
 */
public final class TaskPayloads {

    private TaskPayloads() {
    }

    /** Task created / queued / started payload: goal, bot, conversation, framework, attempt. */
    public static Map<String, Object> lifecycle(AgentTask task) {
        return payload(
                EventPayloadKeys.GOAL, task.goal(),
                EventPayloadKeys.ORIGINAL_PROMPT, task.context().getOrDefault("originalPrompt",
                        task.goal()),
                EventPayloadKeys.BOT_ID, task.botId(),
                EventPayloadKeys.CONVERSATION_ID, conversationId(task),
                EventPayloadKeys.FRAMEWORK, task.framework(),
                EventPayloadKeys.ATTEMPT, task.attempts());
    }

    /** Dispatcher claim: worker, lease and the task moving to RUNNING. */
    public static Map<String, Object> dispatched(AgentTask task, String workerId,
            java.time.Instant leaseExpiresAt, String framework) {
        return payload(
                EventPayloadKeys.STATUS, task.status() == null ? null : task.status().name(),
                EventPayloadKeys.PREVIOUS_STATUS, "QUEUED",
                EventPayloadKeys.WORKER_ID, workerId,
                EventPayloadKeys.LEASE_EXPIRES_AT, leaseExpiresAt == null ? null
                        : leaseExpiresAt.toString(),
                EventPayloadKeys.FRAMEWORK, framework,
                EventPayloadKeys.AGENT_ID, task.agentId(),
                EventPayloadKeys.ATTEMPT, task.attempts(),
                EventPayloadKeys.GOAL, task.goal());
    }

    /** Generic status transition event for clients that render a timeline. */
    public static Map<String, Object> status(AgentTask task, String previous, String next,
            String reason) {
        return payload(
                EventPayloadKeys.STATUS, next,
                EventPayloadKeys.PREVIOUS_STATUS, previous,
                EventPayloadKeys.REASON, reason,
                EventPayloadKeys.ATTEMPT, task.attempts(),
                EventPayloadKeys.GOAL, task.goal());
    }

    /** Task completed payload: the chat reply and memory extraction rely on these keys. */
    public static Map<String, Object> completed(AgentTask task, String resultSummary, String result) {
        return payload(
                EventPayloadKeys.GOAL, task.goal(),
                EventPayloadKeys.ORIGINAL_PROMPT, task.context().getOrDefault("originalPrompt",
                        task.goal()),
                EventPayloadKeys.AI_EDIT_TARGET_ARTIFACT_ID,
                        task.context().get("aiEditTargetArtifactId"),
                EventPayloadKeys.RESULT_SUMMARY, resultSummary,
                EventPayloadKeys.RESULT, result,
                EventPayloadKeys.BOT_ID, task.botId(),
                EventPayloadKeys.CONVERSATION_ID, conversationId(task),
                EventPayloadKeys.FRAMEWORK, task.framework());
    }

    /** Task failed payload. */
    public static Map<String, Object> failed(AgentTask task, String error) {
        return payload(
                EventPayloadKeys.ERROR, error,
                EventPayloadKeys.GOAL, task.goal(),
                EventPayloadKeys.BOT_ID, task.botId(),
                EventPayloadKeys.CONVERSATION_ID, conversationId(task));
    }

    /** Task retrying payload. */
    public static Map<String, Object> retrying(String error, int attempt) {
        return payload(
                EventPayloadKeys.ERROR, error,
                EventPayloadKeys.ATTEMPT, attempt);
    }

    /** Memory extraction request published right after {@code TASK_COMPLETED}. */
    public static Map<String, Object> memoryExtraction(AgentTask task, String resultSummary,
            String result) {
        return payload(
                EventPayloadKeys.USER_ID, task.userId(),
                EventPayloadKeys.BOT_ID, task.botId(),
                EventPayloadKeys.TASK_ID, task.taskId(),
                EventPayloadKeys.CONVERSATION_ID, conversationId(task),
                EventPayloadKeys.GOAL, task.goal(),
                EventPayloadKeys.RESULT, result,
                EventPayloadKeys.RESULT_SUMMARY, resultSummary);
    }

    /** Checkpoint resume hint added to recovery events and run checkpoints. */
    public static Map<String, Object> checkpointHint(RunCheckpoint checkpoint) {
        if (checkpoint == null) {
            return Map.of();
        }
        return payload(
                "checkpointId", checkpoint.checkpointId(),
                "stepIndex", checkpoint.stepIndex(),
                "completedSteps", checkpoint.completedSteps());
    }

    /** Conversation id: the task field wins, the command context is the fallback. */
    public static String conversationId(AgentTask task) {
        if (!Texts.isBlank(task.conversationId())) {
            return task.conversationId();
        }
        Object fromContext = task.context().get(EventPayloadKeys.CONVERSATION_ID);
        return fromContext == null ? null : String.valueOf(fromContext);
    }

    /** Null tolerant map builder; {@code Map.of} rejects null values and events drop absent keys. */
    public static Map<String, Object> payload(Object... keyValues) {
        Map<String, Object> payload = new LinkedHashMap<>();
        for (int i = 0; i + 1 < keyValues.length; i += 2) {
            String key = String.valueOf(keyValues[i]);
            Object value = keyValues[i + 1];
            if (value != null) {
                payload.put(key, value);
            }
        }
        return Map.copyOf(payload);
    }
}