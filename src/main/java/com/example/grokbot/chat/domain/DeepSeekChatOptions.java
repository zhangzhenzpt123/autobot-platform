package com.example.grokbot.chat.domain;

/** DeepSeek application features enabled for one chat turn. */
public record DeepSeekChatOptions(boolean webSearch, boolean readUrl, boolean safetyCheck) {

    public static final DeepSeekChatOptions NONE = new DeepSeekChatOptions(false, false, false);

    public boolean any() {
        return webSearch || readUrl || safetyCheck;
    }
}
