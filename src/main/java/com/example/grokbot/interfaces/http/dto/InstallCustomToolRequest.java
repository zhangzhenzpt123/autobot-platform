package com.example.grokbot.interfaces.http.dto;

import java.util.List;
import java.util.Map;

/** Request to create/update a user-defined HTTP tool. */
public record InstallCustomToolRequest(
        String name,
        String description,
        String method,
        String url,
        Map<String, String> headers,
        String bodyTemplate,
        Map<String, Object> inputSchema,
        String risk,
        Boolean enabled) {

    public com.example.grokbot.tool.custom.CustomToolService.InstallCommand toCommand() {
        return new com.example.grokbot.tool.custom.CustomToolService.InstallCommand(name,
                description, method, url, headers, bodyTemplate, inputSchema, risk, enabled);
    }
}
