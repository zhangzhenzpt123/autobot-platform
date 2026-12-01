package com.example.grokbot.common.persistence;

/** Canonical MongoDB collection names, also used by the in-memory document store. */
public final class Collections {

    public static final String USERS = "users";
    public static final String BOTS = "bots";
    public static final String BOT_CHATS = "bot_chats";
    public static final String CHAT_MESSAGES = "chat_messages";
    public static final String AGENT_TASKS = "agent_tasks";
    public static final String AGENT_RUNS = "agent_runs";
    public static final String AGENT_MESSAGES = "agent_messages";
    public static final String BOT_MEMORIES = "bot_memories";
    public static final String MEMORY_JOBS = "memory_jobs";
    public static final String SKILLS = "skills";
    public static final String ROUTINES = "routines";
    public static final String ROUTINE_RUNS = "routine_runs";
    public static final String TOOL_DEFINITIONS = "tool_definitions";
    public static final String APPROVALS = "approvals";
    public static final String APPROVAL_RULES = "approval_rules";
    public static final String ARTIFACTS = "artifacts";
    public static final String ARTIFACT_SHARES = "artifact_shares";
    public static final String CONVERSATION_SHARES = "conversation_shares";
    public static final String PLATFORM_EVENTS = "platform_events";
    public static final String SANDBOX_INSTANCES = "sandbox_instances";
    public static final String TASK_CHECKPOINTS = "task_checkpoints";
    public static final String MEMORY_VECTORS = "memory_vectors";
    public static final String IDEMPOTENCY_KEYS = "idempotency_keys";
    public static final String ENSEMBLE_RUNS = "ensemble_runs";
    public static final String BRAIN_RUNS = "brain_runs";
    public static final String AI_EDIT_RUNS = "ai_edit_runs";
    public static final String ATTACHMENTS = "attachments";
    public static final String KNOWLEDGE_BASES = "knowledge_bases";
    public static final String KNOWLEDGE_DOCUMENTS = "knowledge_documents";
    public static final String CONVERSATION_SUMMARIES = "conversation_summaries";
    public static final String MEMORY_WORKING = "memory_working";

    private Collections() {
    }
}