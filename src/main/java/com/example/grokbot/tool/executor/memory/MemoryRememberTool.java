package com.example.grokbot.tool.executor.memory;

import com.example.grokbot.common.enums.MemoryLayer;
import com.example.grokbot.common.enums.MemoryType;
import com.example.grokbot.common.enums.RiskLevel;
import com.example.grokbot.memory.MemoryService;
import com.example.grokbot.memory.domain.MemoryWriteCommand;
import com.example.grokbot.tool.ToolExecutor;
import com.example.grokbot.tool.domain.ToolCategory;
import com.example.grokbot.tool.domain.ToolDefinition;
import com.example.grokbot.tool.domain.ToolExecutionContext;
import com.example.grokbot.tool.domain.ToolExecutionResult;
import com.example.grokbot.tool.executor.Args;
import com.example.grokbot.tool.executor.ToolDefinitionProvider;
import com.example.grokbot.tool.executor.ToolDefinitions;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Mono;

/** Persists an explicit memory (LOW risk: internal write only). */
@Component
public class MemoryRememberTool implements ToolExecutor, ToolDefinitionProvider {

    public static final String TOOL_ID = "memory.remember";

    private final MemoryService memoryService;

    public MemoryRememberTool(MemoryService memoryService) {
        this.memoryService = memoryService;
    }

    @Override
    public String toolId() {
        return TOOL_ID;
    }

    @Override
    public ToolDefinition definition() {
        return ToolDefinitions.of(TOOL_ID, "Remember",
                "Persist an explicit durable memory (fact, preference, episode, ...).",
                ToolCategory.MEMORY, RiskLevel.LOW,
                Map.of(
                        "content", ToolDefinitions.property("string", "Memory content"),
                        "type", ToolDefinitions.property("string", "MemoryType name", "FACT"),
                        "importance", ToolDefinitions.property("number", "Importance in [0,1]", 0.6),
                        "tags", ToolDefinitions.property("array", "Optional tags")),
                List.of("content"), Map.of());
    }

    @Override
    public Mono<ToolExecutionResult> execute(ToolExecutionContext context, Map<String, Object> arguments) {
        return Mono.defer(() -> {
            if (context == null || context.userId() == null || context.userId().isBlank()) {
                return Mono.just(ToolExecutionResult.failure("Tenant (userId) is required"));
            }
            String content = Args.requireString(arguments, "content");
            MemoryType type = parseType(Args.string(arguments, "type", "FACT"));
            double importance = Math.max(0.0, Math.min(1.0,
                    Args.doubleValue(arguments, "importance", 0.6)));
            List<String> tags = Args.stringList(arguments, "tags");
            MemoryWriteCommand command = new MemoryWriteCommand(context.userId(), context.botId(), null,
                    context.conversationId(), context.taskId(), type, layerFor(type), content, null,
                    tags, Map.of("source", "memory.remember-tool"), importance, "tool:memory.remember");
            return memoryService.remember(command).thenReturn(remembered(type, importance));
        }).onErrorResume(error -> Mono.just(ToolExecutionResult.failure(
                error.getMessage() == null ? error.getClass().getSimpleName() : error.getMessage())));
    }

    private ToolExecutionResult remembered(MemoryType type, double importance) {
        Map<String, Object> output = new LinkedHashMap<>();
        output.put("remembered", true);
        output.put("type", type.name());
        output.put("importance", importance);
        return new ToolExecutionResult(true, output, null, List.of(), Map.of(), 0);
    }

    private static MemoryType parseType(String value) {
        try {
            return MemoryType.valueOf(value.trim().toUpperCase(Locale.ROOT));
        } catch (RuntimeException error) {
            return MemoryType.FACT;
        }
    }

    private static MemoryLayer layerFor(MemoryType type) {
        return switch (type) {
            case EPISODE, EXPERIENCE -> MemoryLayer.EPISODIC;
            case PREFERENCE, FACT, PROJECT_CONTEXT, PROCEDURE -> MemoryLayer.SEMANTIC;
        };
    }
}
