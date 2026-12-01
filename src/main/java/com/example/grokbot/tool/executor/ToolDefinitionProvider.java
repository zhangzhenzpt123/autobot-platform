package com.example.grokbot.tool.executor;

import com.example.grokbot.tool.domain.ToolDefinition;

/**
 * Implemented by every built-in tool executor so a single startup registrar can publish its
 * metadata without the executor itself depending on the registry.
 */
public interface ToolDefinitionProvider {

    ToolDefinition definition();
}
