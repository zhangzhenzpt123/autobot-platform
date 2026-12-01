package com.example.grokbot.agent.orchestration;

import com.example.grokbot.agent.domain.AgentExecutionContext;
import com.example.grokbot.agent.domain.AgentRuntimeEvent;
import com.example.grokbot.agent.domain.AgentTask;
import com.example.grokbot.agent.runtime.LlmGateway;
import com.example.grokbot.agent.runtime.impl.AgentRuntimeSupport;
import com.example.grokbot.common.enums.TaskPriority;
import com.example.grokbot.common.util.Texts;
import com.example.grokbot.infrastructure.config.AutoBotProperties;
import com.example.grokbot.task.TaskService;
import com.example.grokbot.task.domain.SubmitTaskCommand;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

/**
 * Brain (chief-of-staff) agent: plans a goal, delegates child tasks through {@link TaskService}
 * and aggregates their results.
 *
 * <p>Planning uses {@link LlmGateway} with the {@code ORCHESTRATION_PLANNER} prompt marker and a
 * deterministic fallback, so delegation works offline. Children are real tasks (with
 * {@code parentTaskId}), never in-memory calls, which is what makes {@code WAITING_CHILDREN}
 * recovery possible.
 */
@Component
public class BrainAgent {

    private static final Logger log = LoggerFactory.getLogger(BrainAgent.class);
    /** Marker consumed by the deterministic LLM gateway to return the planner JSON contract. */
    static final String PLANNER_MARKER = "ORCHESTRATION_PLANNER";
    /** Marker consumed by the deterministic LLM gateway to synthesize child results. */
    static final String SYNTHESIS_MARKER = "RESULT_SYNTHESIZER";

    private final ObjectProvider<LlmGateway> llmGateway;
    private final ObjectProvider<TaskService> taskService;
    private final AutoBotProperties properties;

    public BrainAgent(ObjectProvider<LlmGateway> llmGateway, ObjectProvider<TaskService> taskService,
            AutoBotProperties properties) {
        this.llmGateway = llmGateway;
        this.taskService = taskService;
        this.properties = properties;
    }

    /** Plan a goal into subtasks (LLM JSON or deterministic fallback, never fails). */
    public Mono<OrchestrationPlan> plan(AgentExecutionContext context) {
        LlmGateway gateway = llmGateway.getIfAvailable();
        if (gateway == null || !gateway.available()) {
            return Mono.just(DeterministicPlanner.plan(context.goal()));
        }
        LlmGateway.LlmRequest request = new LlmGateway.LlmRequest(
                plannerSystemPrompt(), plannerUserPrompt(context), List.of(), 0.1, 900, Map.of());
        return gateway.complete(request)
                .map(response -> DeterministicPlanner.parse(response.content(), context.goal()))
                .onErrorResume(error -> {
                    log.warn("Planner LLM failed, using deterministic plan: {}", error.toString());
                    return Mono.just(DeterministicPlanner.plan(context.goal()));
                })
                .defaultIfEmpty(DeterministicPlanner.plan(context.goal()));
    }

    /** Stream planning, delegation (one {@code Delegated} event per child) and the terminal event. */
    public Flux<AgentRuntimeEvent> orchestrate(AgentExecutionContext context) {
        return Flux.defer(() -> plan(context).flatMapMany(plan -> {
            TaskService service = taskService.getIfAvailable();
            List<String> childTaskIds = new ArrayList<>();
            List<AgentRuntimeEvent> planned = new ArrayList<>();
            planned.add(new AgentRuntimeEvent.Thinking(
                    "Planned " + plan.subtasks().size() + " subtask(s)"));
            Flux<AgentRuntimeEvent> delegated = service == null || plan.isEmpty()
                    ? Flux.empty()
                    : Flux.fromIterable(plan.subtasks())
                            .concatMap(subtask -> submitChild(context, service, subtask)
                                    .map(task -> {
                                        childTaskIds.add(task.taskId());
                                        return (AgentRuntimeEvent) new AgentRuntimeEvent.Delegated(
                                                task.taskId(), AgentRuntimeSupport.agentId(context),
                                                subtask.goal());
                                    })
                                    .onErrorResume(error -> Mono.just(
                                            new AgentRuntimeEvent.Thinking("delegation failed: "
                                                    + messageOf(error)))));
            Mono<AgentRuntimeEvent> completed = Mono.fromSupplier(
                    () -> new AgentRuntimeEvent.Completed(renderSummary(context, plan, childTaskIds,
                            service == null)));
            return Flux.concat(Flux.fromIterable(planned), delegated, completed);
        })).onErrorResume(error -> {
            log.warn("Brain orchestration failed for run {}: {}", context.runId(),
                    error.toString());
            return Flux.just(new AgentRuntimeEvent.Failed(messageOf(error)));
        });
    }

    /**
     * Aggregate child task results into a final Markdown answer (used when a parent task leaves
     * {@code WAITING_CHILDREN}). Uses the LLM synthesizer when available, deterministic otherwise.
     */
    public Mono<String> aggregateChildren(String parentTaskId) {
        TaskService service = taskService.getIfAvailable();
        if (service == null || Texts.isBlank(parentTaskId)) {
            return Mono.just("");
        }
        return service.children(parentTaskId).flatMap(this::aggregateChildren).defaultIfEmpty("");
    }

    /**
     * Structured synthesis of already loaded child tasks. The deterministic fallback keeps every
     * child's role/status/goal/result instead of blindly concatenating summaries, so a parent task
     * can recover after a restart and still see which worker produced what.
     */
    public Mono<String> aggregateChildren(List<AgentTask> children) {
        String joined = renderChildren(children);
        LlmGateway gateway = llmGateway.getIfAvailable();
        if (gateway == null || !gateway.available()) {
            return Mono.just(joined);
        }
        LlmGateway.LlmRequest request = new LlmGateway.LlmRequest(synthesisSystemPrompt(),
                Texts.truncate(joined, 24_000), List.of(), 0.1, 1200, Map.of());
        return gateway.complete(request)
                .timeout(Duration.ofSeconds(15))
                .map(LlmGateway.LlmResponse::content)
                .filter(content -> !Texts.isBlank(content))
                .onErrorResume(error -> {
                    log.warn("Child synthesis failed, using structured fallback: {}",
                            error.toString());
                    return Mono.just(joined);
                })
                .defaultIfEmpty(joined);
    }

    private Mono<AgentTask> submitChild(AgentExecutionContext context, TaskService service,
            OrchestrationPlan.Subtask subtask) {
        String parentTaskId = context.taskId();
        Map<String, Object> childContext = new LinkedHashMap<>();
        childContext.put("role", subtask.role());
        childContext.put("worker", true);
        childContext.put("orchestrate", false);
        childContext.put("parentAgentId", AgentRuntimeSupport.agentId(context));
        childContext.put("parentRunId", context.runId() == null ? "" : context.runId());
        childContext.put("delegatedGoal", subtask.goal());
        String framework = AgentRuntimeSupport.frameworkOverride(context);
        if (Texts.isBlank(framework)) {
            framework = properties.getAgent().getFramework();
        }
        SubmitTaskCommand command = new SubmitTaskCommand(context.userId(), context.botId(),
                context.conversationId(), parentTaskId, subtask.goal(), TaskPriority.NORMAL,
                framework, "brain-delegate:" + nullSafe(parentTaskId) + ":"
                        + DeterministicPlanner.render(new OrchestrationPlan(List.of(subtask), false,
                                "")).hashCode(),
                childContext);
        return service.submit(command);
    }

    private String renderSummary(AgentExecutionContext context, OrchestrationPlan plan,
            List<String> childTaskIds, boolean taskRuntimeUnavailable) {
        StringBuilder markdown = new StringBuilder();
        markdown.append("# Orchestration plan\n\n");
        markdown.append("Parent task: ").append(nullSafe(context.taskId())).append("\n\n");
        markdown.append(DeterministicPlanner.render(plan));
        markdown.append("\n## Delegation\n");
        if (taskRuntimeUnavailable) {
            markdown.append("Task runtime unavailable; the plan was not delegated.\n");
        } else if (childTaskIds.isEmpty()) {
            markdown.append("No child task was created.\n");
        } else {
            for (String childTaskId : childTaskIds) {
                markdown.append("- child task ").append(childTaskId).append('\n');
            }
        }
        markdown.append("\n## Status\n");
        if (childTaskIds.isEmpty()) {
            markdown.append("COMPLETED\n");
        } else {
            markdown.append("WAITING_CHILDREN: ").append(childTaskIds.size())
                    .append(" child task(s) delegated.\n");
        }
        return markdown.toString();
    }

    private String renderChildren(List<AgentTask> children) {
        StringBuilder markdown = new StringBuilder("## Child results\n");
        if (children == null || children.isEmpty()) {
            return markdown.append("No child tasks.\n").toString();
        }
        for (AgentTask child : children) {
            markdown.append("\n### ").append(child.taskId()).append(" (")
                    .append(child.status()).append(")\n");
            markdown.append("Goal: ").append(Texts.truncate(child.goal(), 400)).append('\n');
            String result = child.resultSummary();
            if (Texts.isBlank(result)) {
                result = child.error();
            }
            markdown.append("Result: ")
                    .append(Texts.isBlank(result) ? "(pending)" : Texts.truncate(result, 1200))
                    .append('\n');
        }
        return markdown.toString();
    }

    private String plannerSystemPrompt() {
        return "You are the " + PLANNER_MARKER + " of a persistent multi-agent platform.\n"
                + "Break the goal into at most 8 independent subtasks. Reply with JSON only:\n"
                + "{\"subtasks\":[{\"role\":\"worker-1\",\"goal\":\"...\","
                + "\"dependsOn\":[]}],\"parallel\":true,\"rationale\":\"...\"}";
    }

    private String plannerUserPrompt(AgentExecutionContext context) {
        return "Goal:\n" + nullSafe(context.goal()) + "\n\nBot: " + nullSafe(context.botId())
                + "\nTask: " + nullSafe(context.taskId());
    }

    private String synthesisSystemPrompt() {
        return "You are the " + SYNTHESIS_MARKER + ". Merge the delegated child results into one "
                + "concise Markdown answer for the user. Do not invent results.";
    }

    private static String nullSafe(Object value) {
        return value == null ? "" : String.valueOf(value);
    }

    private static String messageOf(Throwable error) {
        if (error == null) {
            return "unknown error";
        }
        String message = error.getMessage();
        return Texts.isBlank(message) ? error.getClass().getSimpleName() : message;
    }
}
