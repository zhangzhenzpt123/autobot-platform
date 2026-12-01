package com.example.grokbot.tool.executor.memory;

import com.example.grokbot.common.enums.RiskLevel;
import com.example.grokbot.memory.MemoryService;
import com.example.grokbot.memory.domain.AgentMemory;
import com.example.grokbot.memory.domain.MemoryQuery;
import com.example.grokbot.tool.ToolExecutor;
import com.example.grokbot.tool.domain.ToolCategory;
import com.example.grokbot.tool.domain.ToolDefinition;
import com.example.grokbot.tool.domain.ToolExecutionContext;
import com.example.grokbot.tool.domain.ToolExecutionResult;
import com.example.grokbot.tool.executor.Args;
import com.example.grokbot.tool.executor.ToolDefinitionProvider;
import com.example.grokbot.tool.executor.ToolDefinitions;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Mono;

/** Recalls ranked, compressed long term memories for the current tenant/bot (LOW risk). */
@Component
public class MemorySearchTool implements ToolExecutor, ToolDefinitionProvider {

    public static final String TOOL_ID = "memory.search";

    private final MemoryService memoryService;

    public MemorySearchTool(MemoryService memoryService) {
        this.memoryService = memoryService;
    }

    @Override
    public String toolId() {
        return TOOL_ID;
    }

    @Override
    public ToolDefinition definition() {
        return ToolDefinitions.of(TOOL_ID, "Search memories",
                "Recall ranked long term memories relevant to a query.",
                ToolCategory.MEMORY, RiskLevel.LOW,
                Map.of(
                        "query", ToolDefinitions.property("string", "Recall query text"),
                        "limit", ToolDefinitions.property("integer", "Maximum memories", 5),
                        "charBudget", ToolDefinitions.property("integer", "Prompt character budget", 2000)),
                List.of("query"), Map.of());
    }

    @Override
    public Mono<ToolExecutionResult> execute(ToolExecutionContext context, Map<String, Object> arguments) {
        return Mono.defer(() -> {
            if (context == null || context.userId() == null || context.userId().isBlank()) {
                return Mono.just(ToolExecutionResult.failure("Tenant (userId) is required"));
            }
            String query = Args.requireString(arguments, "query");
            int limit = Math.min(50, Math.max(1, Args.intValue(arguments, "limit", 5)));
            int charBudget = Math.max(200, Args.intValue(arguments, "charBudget", 2000));
            MemoryQuery memoryQuery = new MemoryQuery(context.userId(), context.botId(), null,
                    context.conversationId(), query, null, null, 0.0, limit, charBudget);
            return memoryService.recall(memoryQuery).map(memories -> toResult(query, memories));
        }).onErrorResume(error -> Mono.just(ToolExecutionResult.failure(
                error.getMessage() == null ? error.getClass().getSimpleName() : error.getMessage())));
    }

    private ToolExecutionResult toResult(String query, List<AgentMemory> memories) {
        List<Map<String, Object>> items = new ArrayList<>();
        for (AgentMemory memory : memories) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("memoryId", memory.memoryId());
            item.put("type", memory.type() == null ? null : memory.type().name());
            item.put("layer", memory.layer() == null ? null : memory.layer().name());
            item.put("content", memory.content());
            item.put("importance", memory.importance());
            items.add(item);
        }
        Map<String, Object> output = new LinkedHashMap<>();
        output.put("query", query);
        output.put("count", items.size());
        output.put("memories", items);
        return new ToolExecutionResult(true, output, null, List.of(),
                Map.of("count", items.size()), 0);
    }
}
