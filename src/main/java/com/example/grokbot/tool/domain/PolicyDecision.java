package com.example.grokbot.tool.domain;

/** Decision of the policy engine for a tool invocation. */
public record PolicyDecision(Decision decision, String reason, String approvalId) {

    public enum Decision {
        ALLOW,
        REQUIRE_APPROVAL,
        DENY
    }

    public static PolicyDecision allow(String reason) {
        return new PolicyDecision(Decision.ALLOW, reason, null);
    }

    public static PolicyDecision requireApproval(String approvalId, String reason) {
        return new PolicyDecision(Decision.REQUIRE_APPROVAL, reason, approvalId);
    }

    public static PolicyDecision deny(String reason) {
        return new PolicyDecision(Decision.DENY, reason, null);
    }

    public boolean isAllowed() {
        return decision == Decision.ALLOW;
    }
}
