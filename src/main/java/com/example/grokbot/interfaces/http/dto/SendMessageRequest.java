package com.example.grokbot.interfaces.http.dto;

import java.util.List;
import java.util.Map;

/** HTTP request to post a user message, optionally with uploaded attachment ids. */
public record SendMessageRequest(String content, Map<String, Object> metadata,
        List<String> attachmentIds, Boolean webSearch, Boolean readUrl, Boolean safetyCheck,
        String reasoningEffort, String knowledgeBaseId) {

    public SendMessageRequest(String content, Map<String, Object> metadata) {
        this(content, metadata, List.of(), null, null, null, null, null);
    }

    public SendMessageRequest(String content, Map<String, Object> metadata,
            List<String> attachmentIds) {
        this(content, metadata, attachmentIds, null, null, null, null, null);
    }

    public SendMessageRequest(String content, Map<String, Object> metadata,
            List<String> attachmentIds, Boolean webSearch, Boolean readUrl, Boolean safetyCheck) {
        this(content, metadata, attachmentIds, webSearch, readUrl, safetyCheck, null, null);
    }

    public SendMessageRequest {
        attachmentIds = attachmentIds == null ? List.of() : List.copyOf(attachmentIds);
    }
}
