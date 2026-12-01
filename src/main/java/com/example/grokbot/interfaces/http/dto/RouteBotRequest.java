package com.example.grokbot.interfaces.http.dto;

/** Request to automatically choose a built-in deliverable bot for a prompt. */
public record RouteBotRequest(String prompt, String format, String botId) {
}
