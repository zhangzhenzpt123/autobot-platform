package com.example.grokbot.attachment;

import java.time.Instant;
import java.util.Map;

/** Safe API view of an attachment (text is truncated to a preview). */
public record AttachmentView(
        String attachmentId,
        String userId,
        String name,
        String mimeType,
        long sizeBytes,
        String kind,
        String summary,
        String textPreview,
        int textLength,
        Map<String, Object> metadata,
        Instant createdAt,
        String downloadUrl) {
}
