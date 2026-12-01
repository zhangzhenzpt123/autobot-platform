package com.example.grokbot.tool.executor.task;

import com.example.grokbot.agent.domain.AgentTask;
import com.example.grokbot.common.enums.RiskLevel;
import com.example.grokbot.common.enums.TaskPriority;
import com.example.grokbot.task.TaskService;
import com.example.grokbot.task.domain.SubmitTaskCommand;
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
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Mono;

/** Delegates work to a child task; the parent task waits on the child runtime completion. */
@Component
public class TaskDelegateTool implements ToolExecutor, ToolDefinitionProvider {

    public static final String TOOL_ID = "task.delegate";

    private final ObjectProvider<TaskService> taskService;

    public TaskDelegateTool(ObjectProvider<TaskService> taskService) {
        this.taskService = taskService;
    }

    @Override
    public String toolId() {
        return TOOL_ID;
    }

    @Override
    public ToolDefinition definition() {
        return ToolDefinitions.of(TOOL_ID, "Delegate task",
                "Create a child agent task for a sub goal (parentTaskId is set automatically).",
                ToolCategory.TASK, RiskLevel.LOW,
                Map.of(
                        "goal", ToolDefinitions.property("string", "Child task goal"),
                        "priority", ToolDefinitions.property("string", "TaskPriority name", "NORMAL"),
                        "framework", ToolDefinitions.property("string", "Optional runtime framework"),
                        "idempotencyKey", ToolDefinitions.property("string", "Optional idempotency key")),
                List.of("goal"), Map.of());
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
            String goal = Args.requireString(arguments, "goal");
            TaskPriority priority = parsePriority(Args.string(arguments, "priority", "NORMAL"));
            SubmitTaskCommand command = new SubmitTaskCommand(context.userId(), context.botId(),
                    context.conversationId(), context.taskId(), goal, priority,
                    Args.string(arguments, "framework", null),
                    Args.string(arguments, "idempotencyKey", null),
                    Map.of("delegatedByTool", TOOL_ID, "parentTaskId", context.taskId() == null ? "" : context.taskId()));
            return service.submit(command).map(this::toResult);
        }).onErrorResume(error -> Mono.just(ToolExecutionResult.failure(
                error.getMessage() == null ? error.getClass().getSimpleName() : error.getMessage())));
    }

    private ToolExecutionResult toResult(AgentTask task) {
        Map<String, Object> output = new LinkedHashMap<>();
        output.put("taskId", task.taskId());
        output.put("parentTaskId", task.parentTaskId());
        output.put("status", task.status() == null ? null : task.status().name());
        output.put("priority", task.priority() == null ? null : task.priority().name());
        return new ToolExecutionResult(true, output, null, List.of(),
                Map.of("childTaskId", task.taskId()), 0);
    }

    private static TaskPriority parsePriority(String value) {
        try {
            return TaskPriority.valueOf(value.trim().toUpperCase(Locale.ROOT));
        } catch (RuntimeException error) {
            return TaskPriority.NORMAL;
        }
    }
}
