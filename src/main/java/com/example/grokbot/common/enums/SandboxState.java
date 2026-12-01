package com.example.grokbot.common.enums;

import java.util.EnumSet;
import java.util.Set;

/** Sandbox instance lifecycle: CREATED -> PROVISIONING -> READY <-> PAUSED -> STOPPED -> DESTROYED. */
public enum SandboxState {
    CREATED,
    PROVISIONING,
    READY,
    RUNNING,
    PAUSED,
    STOPPED,
    DESTROYED;

    private static final java.util.Map<SandboxState, Set<SandboxState>> ALLOWED = new java.util.EnumMap<>(SandboxState.class);

    static {
        ALLOWED.put(CREATED, EnumSet.of(PROVISIONING, STOPPED, DESTROYED));
        ALLOWED.put(PROVISIONING, EnumSet.of(READY, STOPPED, DESTROYED));
        ALLOWED.put(READY, EnumSet.of(RUNNING, PAUSED, STOPPED, DESTROYED));
        ALLOWED.put(RUNNING, EnumSet.of(READY, PAUSED, STOPPED, DESTROYED));
        ALLOWED.put(PAUSED, EnumSet.of(RUNNING, READY, STOPPED, DESTROYED));
        ALLOWED.put(STOPPED, EnumSet.of(DESTROYED));
        ALLOWED.put(DESTROYED, EnumSet.noneOf(SandboxState.class));
    }

    public boolean canTransitionTo(SandboxState target) {
        return ALLOWED.getOrDefault(this, Set.of()).contains(target);
    }
}
