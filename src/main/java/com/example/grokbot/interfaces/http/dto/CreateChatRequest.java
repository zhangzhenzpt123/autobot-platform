package com.example.grokbot.interfaces.http.dto;

import java.util.List;

/** HTTP request to open a chat with a bot (or a group of bots). */
public record CreateChatRequest(String title, String type, List<String> participantBotIds) {
}
