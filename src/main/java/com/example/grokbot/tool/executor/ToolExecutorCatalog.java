package com.example.grokbot.tool.executor;

import com.example.grokbot.tool.ToolExecutor;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/**
 * Mutable index of {@link ToolExecutor}s. Built-in executors are injected as beans; MCP sync adds
 * dynamic executors at runtime. The invoker only depends on this catalog, never on concrete
 * executor classes.
 */
@Component
public class ToolExecutorCatalog {

    private final ConcurrentHashMap<String, ToolExecutor> executors = new ConcurrentHashMap<>();

    @Autowired
    public ToolExecutorCatalog(List<ToolExecutor> builtInExecutors) {
        if (builtInExecutors != null) {
            for (ToolExecutor executor : builtInExecutors) {
                register(executor);
            }
        }
    }

    public ToolExecutorCatalog() {
        this(List.of());
    }

    public void register(ToolExecutor executor) {
        if (executor == null || executor.toolId() == null || executor.toolId().isBlank()) {
            throw new IllegalArgumentException("Tool executor must declare a non blank toolId");
        }
        executors.put(executor.toolId(), executor);
    }

    public void unregister(String toolId) {
        if (toolId != null) {
            executors.remove(toolId);
        }
    }

    public ToolExecutor get(String toolId) {
        return toolId == null ? null : executors.get(toolId);
    }

    public Map<String, ToolExecutor> snapshot() {
        return Map.copyOf(executors);
    }
}
