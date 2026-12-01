package com.example.grokbot.tool.mcp;

import com.example.grokbot.common.enums.RiskLevel;
import java.util.List;
import java.util.Map;

/**
 * A user-installed MCP server definition. Config-file servers stay in
 * {@link McpProperties.Server}; these records are created from the console/API, persisted to disk
 * and synchronised the same way (list tools, register definitions + executors).
 */
public record InstalledMcpServer(
        String id,
        String name,
        String transport,
        String url,
        String command,
        List<String> args,
        Map<String, String> env,
        RiskLevel risk,
        boolean enabled,
        String status,
        int toolCount,
        String lastError,
        String createdAt,
        String updatedAt) {

    public InstalledMcpServer {
        args = args == null ? List.of() : List.copyOf(args);
        env = env == null ? Map.of() : Map.copyOf(env);
        transport = transport == null || transport.isBlank() ? "sse" : transport;
        risk = risk == null ? RiskLevel.MEDIUM : risk;
        status = status == null || status.isBlank() ? "PENDING" : status;
    }
}
