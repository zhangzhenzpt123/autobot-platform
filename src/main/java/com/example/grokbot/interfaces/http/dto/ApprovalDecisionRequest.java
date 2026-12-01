package com.example.grokbot.interfaces.http.dto;

/** HTTP request to decide an approval. */
public record ApprovalDecisionRequest(String decision, String decidedBy) {
}
