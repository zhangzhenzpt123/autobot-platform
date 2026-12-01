package com.example.grokbot.deliverable;

import java.nio.charset.StandardCharsets;
import java.util.Map;

/**
 * Rendered deliverable document ready to be stored as an artifact. Text formats use
 * {@link #content()}; binary formats (PPTX) carry their bytes in {@link #binaryContent()} and keep a
 * Markdown outline in {@link #content()} for preview/search/AI-edit input.
 */
public record DeliverableDocument(
        DeliverableFormat format,
        String fileName,
        String mimeType,
        String content,
        byte[] binaryContent,
        String title,
        Map<String, Object> metadata) {

    public DeliverableDocument {
        content = content == null ? "" : content;
        metadata = metadata == null ? Map.of() : Map.copyOf(metadata);
    }

    /** Text-only constructor for the existing formats. */
    public DeliverableDocument(DeliverableFormat format, String fileName, String mimeType,
            String content, String title, Map<String, Object> metadata) {
        this(format, fileName, mimeType, content, null, title, metadata);
    }

    /** Canonical artifact bytes: binary content when present, UTF-8 text otherwise. */
    public byte[] bytes() {
        return binaryContent != null ? binaryContent.clone()
                : content.getBytes(StandardCharsets.UTF_8);
    }

    public boolean binary() {
        return binaryContent != null;
    }
}
