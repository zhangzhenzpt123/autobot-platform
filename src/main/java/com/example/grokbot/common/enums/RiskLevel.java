package com.example.grokbot.common.enums;

/** Risk classification used by the policy engine and Auto Review. */
public enum RiskLevel {
    LOW,
    MEDIUM,
    HIGH,
    CRITICAL;

    public boolean requiresReview() {
        return this == HIGH || this == CRITICAL;
    }
}
