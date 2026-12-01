package com.example.grokbot.deliverable;

import java.time.Instant;

/** Result of a deliverable generation: a persisted artifact plus download/preview metadata. */
public record DeliverableResult(
        String artifactId,
        String userId,
        String botId,
        String taskId,
        String format,
        String formatLabel,
        String fileName,
        String mimeType,
        long sizeBytes,
        String title,
        String downloadUrl,
        Instant createdAt) {
}
