package com.example.grokbot.interfaces.http.dto;

import java.util.Map;

/** HTTP request to provision a sandbox. */
public record CreateSandboxRequest(String botId, Map<String, Object> metadata) {
}
