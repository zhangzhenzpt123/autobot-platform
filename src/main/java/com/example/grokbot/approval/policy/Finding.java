package com.example.grokbot.approval.policy;

import com.example.grokbot.common.enums.RiskLevel;

/**
 * Result of a deterministic security check performed by the policy engine. A {@code FORBIDDEN}
 * finding is blocked in code, a {@code SENSITIVE} finding is escalated to human approval.
 */
public record Finding(Verdict verdict, RiskLevel risk, String reason) {

    /** Severity of a deterministic security finding. */
    public enum Verdict {
        SAFE,
        SENSITIVE,
        FORBIDDEN
    }

    private static final Finding SAFE = new Finding(Verdict.SAFE, RiskLevel.LOW, "");

    public static Finding safe() {
        return SAFE;
    }

    public static Finding sensitive(RiskLevel risk, String reason) {
        return new Finding(Verdict.SENSITIVE, risk, reason);
    }

    public static Finding forbidden(String reason) {
        return new Finding(Verdict.FORBIDDEN, RiskLevel.CRITICAL, reason);
    }

    public boolean isForbidden() {
        return verdict == Verdict.FORBIDDEN;
    }

    public boolean isSensitive() {
        return verdict == Verdict.SENSITIVE;
    }
}
