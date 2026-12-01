package com.example.grokbot.tool.mcp;

import reactor.core.publisher.Mono;

/** Discovers external tools (MCP today) and registers their definitions + executors. */
public interface ToolSyncService {

    /** Registers every discovered tool and returns the number of registered tools. */
    Mono<Integer> syncAll();
}
