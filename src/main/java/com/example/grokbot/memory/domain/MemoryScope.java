package com.example.grokbot.memory.domain;

/** Scope selector used by forget operations. Null fields mean "not constrained". */
public record MemoryScope(String userId, String botId, String projectId) {
}
