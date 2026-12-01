package com.example.grokbot.tool;

import com.example.grokbot.tool.domain.ToolExecutionContext;
import com.example.grokbot.tool.domain.ToolExecutionResult;
import java.util.Map;
import reactor.core.publisher.Mono;

/** Executes one tool id. Implementations must be non blocking and sandboxed. */
public interface ToolExecutor {

    String toolId();

    Mono<ToolExecutionResult> execute(ToolExecutionContext context, Map<String, Object> arguments);

    /** Whether this executor is currently usable (e.g. sandbox provider reachable). */
    default boolean available() {
        return true;
    }
}
