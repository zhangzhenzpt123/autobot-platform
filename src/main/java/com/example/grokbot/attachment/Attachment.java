package com.example.grokbot.attachment;

import java.time.Instant;
import java.util.Map;

/** A user-uploaded attachment with locally parsed text/metadata. */
public record Attachment(
        String attachmentId,
        String userId,
        String name,
        String mimeType,
        long sizeBytes,
        String kind,
        String storageKey,
        String summary,
        String text,
        Map<String, Object> metadata,
        Instant createdAt) {

    public Attachment {
        metadata = metadata == null ? Map.of() : Map.copyOf(metadata);
        text = text == null ? "" : text;
        summary = summary == null ? "" : summary;
    }
}
