package com.example.grokbot.interfaces.http.dto;

import java.util.List;
import java.util.Map;

/** HTTP request to persist a memory. */
public record RememberRequest(
        String botId,
        String projectId,
        String conversationId,
        String type,
        String layer,
        String content,
        String summary,
        List<String> tags,
        Map<String, Object> metadata,
        Double importance) {
}
