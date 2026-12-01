package com.example.grokbot.tool.executor.skill;

import com.example.grokbot.common.enums.PlatformEventType;
import com.example.grokbot.common.enums.RiskLevel;
import com.example.grokbot.event.EventPayloadKeys;
import com.example.grokbot.event.PlatformEventService;
import com.example.grokbot.skill.SkillExecutor;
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

/**
 * Renders a skill into an executable goal. This tool deliberately does not execute the goal:
 * orchestrators hand the rendered goal to {@code task.delegate} so the skill runs as a proper
 * child task with its own runs/checkpoints.
 */
@Component
public class SkillRunTool implements ToolExecutor, ToolDefinitionProvider {

    public static final String TOOL_ID = "skill.run";

    private final ObjectProvider<SkillExecutor> skillExecutor;
    private final ObjectProvider<PlatformEventService> events;

    public SkillRunTool(ObjectProvider<SkillExecutor> skillExecutor,
            ObjectProvider<PlatformEventService> events) {
        this.skillExecutor = skillExecutor;
        this.events = events;
    }

    @Override
    public String toolId() {
        return TOOL_ID;
    }

    @Override
    public ToolDefinition definition() {
        return ToolDefinitions.of(TOOL_ID, "Run skill",
                "Validate skill inputs and render the skill instructions into an agent goal.",
                ToolCategory.SKILL, RiskLevel.LOW,
                Map.of(
                        "skillId", ToolDefinitions.property("string", "Registered skill id"),
                        "input", ToolDefinitions.property("object", "Skill input values")),
                List.of("skillId"), Map.of());
    }

    @Override
    public Mono<ToolExecutionResult> execute(ToolExecutionContext context, Map<String, Object> arguments) {
        return Mono.defer(() -> {
            SkillExecutor executor = skillExecutor.getIfAvailable();
            if (executor == null) {
                return Mono.just(ToolExecutionResult.failure("Skill executor is not available"));
            }
            String skillId = Args.requireString(arguments, "skillId");
            Map<String, Object> input = Args.map(arguments, "input");
            SkillExecutor.SkillExecutionCommand command = new SkillExecutor.SkillExecutionCommand(
                    context == null ? null : context.userId(),
                    context == null ? null : context.botId(), skillId,
                    context == null ? null : context.taskId(), input);
            Map<String, Object> started = skillPayload(skillId, input);
            emit(context, PlatformEventType.SKILL_STARTED, started);
            long begin = System.nanoTime();
            return executor.execute(command)
                    .map(result -> {
                        Map<String, Object> output = new LinkedHashMap<>();
                        output.put("skillId", result.skill().skillId());
                        output.put("goal", result.goal());
                        output.put("renderedInstructions", result.renderedInstructions());
                        output.put("validatedInput", result.validatedInput());
                        Map<String, Object> completed = skillPayload(result.skill().skillId(), input);
                        completed.put(EventPayloadKeys.SKILL_NAME, result.skill().name());
                        completed.put(EventPayloadKeys.DURATION_MS, elapsedMs(begin));
                        emit(context, PlatformEventType.SKILL_COMPLETED, completed);
                        return new ToolExecutionResult(true, output, null, List.of(),
                                Map.of("skillId", result.skill().skillId()), 0);
                    })
                    .onErrorResume(error -> {
                        Map<String, Object> failed = skillPayload(skillId, input);
                        failed.put(EventPayloadKeys.ERROR, messageOf(error));
                        failed.put(EventPayloadKeys.DURATION_MS, elapsedMs(begin));
                        emit(context, PlatformEventType.SKILL_FAILED, failed);
                        return Mono.just(ToolExecutionResult.failure(messageOf(error)));
                    });
        }).onErrorResume(error -> Mono.just(ToolExecutionResult.failure(messageOf(error))));
    }

    private static Map<String, Object> skillPayload(String skillId, Map<String, Object> input) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put(EventPayloadKeys.SKILL_ID, skillId);
        payload.put(EventPayloadKeys.SKILL_INPUT, input == null ? Map.of() : input);
        return payload;
    }

    private void emit(ToolExecutionContext context, PlatformEventType type,
            Map<String, Object> payload) {
        PlatformEventService service = events == null ? null : events.getIfAvailable();
        if (service == null) {
            return;
        }
        String userId = context == null ? null : context.userId();
        if (userId == null || userId.isBlank()) {
            return;
        }
        service.emit(userId, context.botId(), context.taskId(), context.runId(), null, null,
                        type, payload)
                .subscribe(ignored -> {
                }, error -> {
                });
    }

    private static long elapsedMs(long beginNanos) {
        return Math.max(0, (System.nanoTime() - beginNanos) / 1_000_000L);
    }

    private static String messageOf(Throwable error) {
        return error == null ? "unknown error"
                : (error.getMessage() == null || error.getMessage().isBlank()
                        ? error.getClass().getSimpleName() : error.getMessage());
    }
}
