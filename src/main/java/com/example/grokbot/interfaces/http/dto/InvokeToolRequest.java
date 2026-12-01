package com.example.grokbot.interfaces.http.dto;

import java.util.Map;

/** HTTP request to invoke a tool directly (admin / debugging). */
public record InvokeToolRequest(String botId, String taskId, Map<String, Object> arguments) {
}
