package com.example.grokbot.chat.domain;

import java.util.List;
import java.util.Map;

/** Command used to post a user message and trigger bot work. */
public record SendMessageCommand(
        String content,
        Map<String, Object> metadata,
        List<String> attachmentIds,
        DeepSeekChatOptions deepseek,
        String reasoningEffort) {

    public SendMessageCommand(String content, Map<String, Object> metadata) {
        this(content, metadata, List.of(), DeepSeekChatOptions.NONE, null);
    }

    public SendMessageCommand(String content, Map<String, Object> metadata,
            List<String> attachmentIds) {
        this(content, metadata, attachmentIds, DeepSeekChatOptions.NONE, null);
    }

    public SendMessageCommand(String content, Map<String, Object> metadata,
            List<String> attachmentIds, DeepSeekChatOptions deepseek) {
        this(content, metadata, attachmentIds, deepseek, null);
    }

    public SendMessageCommand {
        metadata = metadata == null ? Map.of() : Map.copyOf(metadata);
        attachmentIds = attachmentIds == null ? List.of() : List.copyOf(attachmentIds);
        deepseek = deepseek == null ? DeepSeekChatOptions.NONE : deepseek;
    }
}
