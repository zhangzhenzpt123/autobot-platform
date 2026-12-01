package com.example.grokbot.deliverable;

import java.util.Map;

/** Input for a deliverable generation (title/prompt/content are all optional but one is required). */
public record DeliverableRequest(
        String userId,
        String botId,
        String taskId,
        DeliverableFormat format,
        String title,
        String prompt,
        String content,
        Map<String, Object> metadata) {

    public DeliverableRequest {
        metadata = metadata == null ? Map.of() : Map.copyOf(metadata);
    }

    public String effectiveSource() {
        if (content != null && !content.isBlank()) {
            return content;
        }
        return prompt == null ? "" : prompt;
    }
}
