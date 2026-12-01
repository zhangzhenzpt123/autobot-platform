package com.example.grokbot.common.enums;

import java.util.EnumSet;
import java.util.Set;

/**
 * Lifecycle of an {@code AgentTask}. Task lifecycle is deliberately independent from
 * {@link RunStatus}: one task is executed by one or more runs (retries, resume, replanning).
 */
public enum TaskStatus {
    CREATED,
    QUEUED,
    RUNNING,
    WAITING_APPROVAL,
    WAITING_CHILDREN,
    PAUSED,
    RETRYING,
    SUCCEEDED,
    FAILED,
    CANCELLED,
    EXPIRED;

    private static final java.util.Map<TaskStatus, Set<TaskStatus>> ALLOWED = new java.util.EnumMap<>(TaskStatus.class);

    static {
        ALLOWED.put(CREATED, EnumSet.of(QUEUED, PAUSED, CANCELLED, EXPIRED, FAILED));
        ALLOWED.put(QUEUED, EnumSet.of(RUNNING, PAUSED, RETRYING, CANCELLED, EXPIRED, FAILED));
        ALLOWED.put(RUNNING, EnumSet.of(WAITING_APPROVAL, WAITING_CHILDREN, PAUSED, RETRYING, SUCCEEDED, FAILED, CANCELLED));
        ALLOWED.put(WAITING_APPROVAL, EnumSet.of(RUNNING, PAUSED, RETRYING, FAILED, CANCELLED, EXPIRED));
        ALLOWED.put(WAITING_CHILDREN, EnumSet.of(RUNNING, PAUSED, RETRYING, SUCCEEDED, FAILED, CANCELLED, EXPIRED));
        ALLOWED.put(RETRYING, EnumSet.of(RUNNING, QUEUED, PAUSED, FAILED, CANCELLED, EXPIRED));
        ALLOWED.put(PAUSED, EnumSet.of(QUEUED, CANCELLED));
        ALLOWED.put(SUCCEEDED, EnumSet.noneOf(TaskStatus.class));
        ALLOWED.put(FAILED, EnumSet.of(RETRYING));
        ALLOWED.put(CANCELLED, EnumSet.noneOf(TaskStatus.class));
        ALLOWED.put(EXPIRED, EnumSet.noneOf(TaskStatus.class));
    }

    /** @return true when a task may move from this status to {@code target}. */
    public boolean canTransitionTo(TaskStatus target) {
        return ALLOWED.getOrDefault(this, Set.of()).contains(target);
    }

    public boolean isTerminal() {
        return this == SUCCEEDED || this == FAILED || this == CANCELLED || this == EXPIRED;
    }

    public boolean isActive() {
        return this == QUEUED || this == RUNNING || this == WAITING_APPROVAL
                || this == WAITING_CHILDREN || this == PAUSED || this == RETRYING;
    }
}