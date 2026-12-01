package com.example.grokbot.agent.domain;

import com.example.grokbot.common.enums.ApprovalDecision;
import java.util.Map;

/** Command used to resume a suspended run (HITL approval, external tool result, ...). */
public record AgentResumeCommand(
        String runId,
        String approvalId,
        ApprovalDecision decision,
        Map<String, Object> payload) {

    public AgentResumeCommand {
        payload = payload == null ? Map.of() : Map.copyOf(payload);
    }
}
