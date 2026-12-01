package com.example.grokbot.tool.executor.task;

import com.example.grokbot.agent.domain.AgentTask;
import com.example.grokbot.common.enums.RiskLevel;
import com.example.grokbot.common.error.NotFoundException;
import com.example.grokbot.task.TaskService;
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
import java.util.Map;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Mono;

/** Reads the durable status/result of a task for the current tenant. */
@Component
public class TaskStatusTool implements ToolExecutor, ToolDefinitionProvider {

    public static final String TOOL_ID = "task.status";

    private final ObjectProvider<TaskService> taskService;

    public TaskStatusTool(ObjectProvider<TaskService> taskService) {
        this.taskService = taskService;
    }

    @Override
    public String toolId() {
        return TOOL_ID;
    }

    @Override
    public ToolDefinition definition() {
        return ToolDefinitions.of(TOOL_ID, "Task status",
                "Read the current status, result summary and error of a task.",
                ToolCategory.TASK, RiskLevel.LOW,
                Map.of("taskId", ToolDefinitions.property("string", "Task id to inspect")),
                List.of("taskId"), Map.of());
    }

    @Override
    public Mono<ToolExecutionResult> execute(ToolExecutionContext context, Map<String, Object> arguments) {
        return Mono.defer(() -> {
            TaskService service = taskService.getIfAvailable();
            if (service == null) {
                return Mono.just(ToolExecutionResult.failure("Task service is not available"));
            }
            if (context == null || context.userId() == null || context.userId().isBlank()) {
                return Mono.just(ToolExecutionResult.failure("Tenant (userId) is required"));
            }
            String taskId = Args.requireString(arguments, "taskId");
            return service.get(context.userId(), taskId)
                    .switchIfEmpty(Mono.error(new NotFoundException("task", taskId)))
                    .map(this::toResult);
        }).onErrorResume(error -> Mono.just(ToolExecutionResult.failure(
                error.getMessage() == null ? error.getClass().getSimpleName() : error.getMessage())));
    }

    private ToolExecutionResult toResult(AgentTask task) {
        Map<String, Object> output = new LinkedHashMap<>();
        output.put("taskId", task.taskId());
        output.put("parentTaskId", task.parentTaskId());
        output.put("status", task.status() == null ? null : task.status().name());
        output.put("goal", task.goal());
        output.put("resultSummary", task.resultSummary());
        output.put("error", task.error());
        output.put("attempts", task.attempts());
        return new ToolExecutionResult(true, output, null, List.of(), Map.of(), 0);
    }
}
