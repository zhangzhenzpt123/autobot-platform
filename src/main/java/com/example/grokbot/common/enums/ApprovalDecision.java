package com.example.grokbot.common.enums;

/**
 * Human decision on an approval request. {@code ALLOW_ALWAYS} never means "allow anything":
 * it materialises a narrowly scoped {@code ApprovalRule} (tool + scope + ttl).
 */
public enum ApprovalDecision {
    ALLOW_ONCE,
    ALLOW_ALWAYS,
    DENY
}
