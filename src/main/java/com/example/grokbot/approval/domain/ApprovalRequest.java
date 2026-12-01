package com.example.grokbot.approval.domain;

import com.example.grokbot.common.enums.ApprovalDecision;
import com.example.grokbot.common.enums.RiskLevel;
import java.time.Instant;
import java.util.Map;

/** A human-in-the-loop approval request for a high risk action. */
public record ApprovalRequest(
        String approvalId,
        String userId,
        String botId,
        String taskId,
        String runId,
        String toolId,
        Map<String, Object> arguments,
        String reason,
        RiskLevel risk,
        String status,
        ApprovalDecision decision,
        String decidedBy,
        Instant expiresAt,
        Instant createdAt,
        Instant decidedAt) {

    public ApprovalRequest {
        arguments = arguments == null ? Map.of() : Map.copyOf(arguments);
        risk = risk == null ? RiskLevel.HIGH : risk;
    }

    public boolean isPending() {
        return "PENDING".equals(status);
    }
}
