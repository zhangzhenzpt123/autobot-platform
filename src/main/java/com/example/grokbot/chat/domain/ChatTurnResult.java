package com.example.grokbot.chat.domain;

import java.util.List;

/** Result of posting a user message: persisted message plus one task per addressed bot. */
public record ChatTurnResult(
        ChatMessage userMessage,
        List<String> taskIds,
        List<String> botIds) {
}
