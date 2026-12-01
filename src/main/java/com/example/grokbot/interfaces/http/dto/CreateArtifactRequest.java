package com.example.grokbot.interfaces.http.dto;

import java.util.Map;

/** HTTP request to create an artifact from base64 content. */
public record CreateArtifactRequest(
        String botId,
        String taskId,
        String name,
        String mimeType,
        String type,
        String base64Content,
        Map<String, Object> metadata) {
}
