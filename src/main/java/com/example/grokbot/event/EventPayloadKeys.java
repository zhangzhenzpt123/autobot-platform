package com.example.grokbot.event;

/** Canonical payload keys for {@code PlatformEvent}s (stable API for consumers/listeners). */
public final class EventPayloadKeys {

    public static final String GOAL = "goal";
    public static final String TITLE = "title";
    public static final String ORIGINAL_PROMPT = "originalPrompt";
    public static final String AI_EDIT_TARGET_ARTIFACT_ID = "aiEditTargetArtifactId";
    public static final String RESULT = "result";
    public static final String RESULT_SUMMARY = "resultSummary";
    public static final String ERROR = "error";
    public static final String USER_ID = "userId";
    public static final String BOT_ID = "botId";
    public static final String TASK_ID = "taskId";
    public static final String RUN_ID = "runId";
    public static final String CONVERSATION_ID = "conversationId";
    public static final String PARENT_TASK_ID = "parentTaskId";
    public static final String AGENT_ID = "agentId";
    public static final String CHILD_TASK_ID = "childTaskId";
    public static final String TOOL_ID = "toolId";
    public static final String TOOL_NAME = "toolName";
    public static final String TOOL_ARGS = "arguments";
    public static final String APPROVAL_ID = "approvalId";
    public static final String REASON = "reason";
    public static final String FRAMEWORK = "framework";
    public static final String SKILL_ID = "skillId";
    public static final String ROUTINE_ID = "routineId";
    public static final String ARTIFACT_ID = "artifactId";
    public static final String ATTEMPT = "attempt";
    public static final String SEQUENCE = "sequence";
    public static final String STATUS = "status";
    public static final String PREVIOUS_STATUS = "previousStatus";
    public static final String WORKER_ID = "workerId";
    public static final String LEASE_EXPIRES_AT = "leaseExpiresAt";
    public static final String STEP_ID = "stepId";
    public static final String STEP_INDEX = "stepIndex";
    public static final String STEP_TITLE = "stepTitle";
    public static final String SKILL_NAME = "skillName";
    public static final String SKILL_INPUT = "skillInput";
    public static final String DELIVERABLE_FORMAT = "deliverableFormat";
    public static final String VALID = "valid";
    public static final String MESSAGE = "message";
    public static final String DETAILS = "details";
    public static final String QUALITY_SCORE = "qualityScore";
    public static final String FINDINGS = "findings";
    public static final String REPAIR_ATTEMPT = "repairAttempt";
    public static final String REPAIR_ATTEMPTS = "repairAttempts";
    public static final String DURATION_MS = "durationMs";
    public static final String SUCCESS = "success";

    private EventPayloadKeys() {
    }
}