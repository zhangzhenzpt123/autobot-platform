package com.example.grokbot.interfaces.http.dto;

import java.util.List;
import java.util.Map;

/** Request to install a third-party MCP server from the console/API. */
public record InstallMcpServerRequest(
        String name,
        String transport,
        String url,
        String command,
        List<String> args,
        Map<String, String> env,
        String risk,
        Boolean enabled) {

    public com.example.grokbot.tool.mcp.McpServerService.InstallCommand toCommand() {
        return new com.example.grokbot.tool.mcp.McpServerService.InstallCommand(name, transport,
                url, command, args, env, risk, enabled);
    }
}
