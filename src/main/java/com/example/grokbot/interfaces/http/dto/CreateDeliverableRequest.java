package com.example.grokbot.interfaces.http.dto;

import java.util.Map;

/** HTTP request to generate a deliverable directly (used by the web console and integrations). */
public record CreateDeliverableRequest(
        String botId,
        String format,
        String title,
        String prompt,
        String content,
        Map<String, Object> metadata) {
}
