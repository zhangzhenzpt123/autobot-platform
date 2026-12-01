package com.example.grokbot.interfaces.http.dto;

import java.util.Map;

/** HTTP request to execute a command in a sandbox. */
public record RunCommandRequest(String command, String workingDirectory, String timeoutSeconds,
        Map<String, String> environment) {
}
