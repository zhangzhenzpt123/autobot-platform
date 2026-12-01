package com.example.grokbot.interfaces.http.dto;

import java.util.List;

/** Built-in deliverable bot descriptor exposed to the web console. */
public record BuiltinBotView(
        String botId,
        String name,
        String role,
        String description,
        String format,
        String formatLabel,
        String extension,
        String mimeType,
        String samplePrompt,
        List<String> skillIds) {
}
