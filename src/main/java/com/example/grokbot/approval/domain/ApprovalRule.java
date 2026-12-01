package com.example.grokbot.approval.domain;

import java.time.Instant;
import java.util.List;
import java.util.Map;

/**
 * A scoped grant created by ALLOW_ALWAYS. It is intentionally narrow: one tool, an optional
 * argument/command pattern, an optional path scope and a TTL. It never means "allow everything".
 */
public record ApprovalRule(
        String ruleId,
        String userId,
        String botId,
        String toolId,
        String argumentPattern,
        String pathScope,
        List<String> allowedCommands,
        Map<String, Object> metadata,
        Instant createdAt,
        Instant expiresAt) {

    public ApprovalRule {
        allowedCommands = allowedCommands == null ? List.of() : List.copyOf(allowedCommands);
        metadata = metadata == null ? Map.of() : Map.copyOf(metadata);
    }

    public boolean isActive(Instant now) {
        return expiresAt == null || expiresAt.isAfter(now);
    }
}
