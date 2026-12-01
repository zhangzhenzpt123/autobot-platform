package com.example.grokbot.common.enums;

/** Scheduling priority of a task. */
public enum TaskPriority {
    LOW(0),
    NORMAL(5),
    HIGH(8),
    URGENT(10);

    private final int weight;

    TaskPriority(int weight) {
        this.weight = weight;
    }

    public int weight() {
        return weight;
    }
}
