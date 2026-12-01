package com.example.grokbot.deliverable;

/** API descriptor of a deliverable format and the built-in bot that produces it. */
public record DeliverableFormatDescriptor(
        String format,
        String label,
        String extension,
        String mimeType,
        String description,
        String botId,
        String botName) {
}
