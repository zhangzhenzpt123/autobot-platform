package com.example.grokbot.common.enums;

/** Lifecycle of a single execution attempt inside an {@code AgentTask}. */
public enum RunStatus {
    CREATED,
    RUNNING,
    WAITING_TOOL,
    WAITING_APPROVAL,
    COMPLETED,
    FAILED,
    CANCELLED;

    public boolean isTerminal() {
        return this == COMPLETED || this == FAILED || this == CANCELLED;
    }
}
