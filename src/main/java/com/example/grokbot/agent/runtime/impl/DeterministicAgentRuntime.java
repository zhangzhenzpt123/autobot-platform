package com.example.grokbot.agent.runtime.impl;

import com.example.grokbot.agent.domain.AgentExecutionContext;
import com.example.grokbot.agent.domain.AgentResumeCommand;
import com.example.grokbot.agent.domain.AgentRunResult;
import com.example.grokbot.agent.domain.AgentRuntimeEvent;
import com.example.grokbot.agent.runtime.AgentFrameworkNames;
import com.example.grokbot.agent.runtime.AgentRuntime;
import com.example.grokbot.common.enums.TaskPriority;
import com.example.grokbot.common.util.Ids;
import com.example.grokbot.common.util.Texts;
import com.example.grokbot.task.TaskService;
import com.example.grokbot.task.domain.SubmitTaskCommand;
import com.example.grokbot.tool.ToolInvoker;
import com.example.grokbot.tool.domain.ToolExecutionResult;
import com.example.grokbot.tool.domain.ToolInvocation;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

/**
 * Deterministic, dependency free agent runtime used as the offline default and the e2e fallback.
 *
 * <p>It decomposes the goal by lines and explicit markers, executes the configured tool calls
 * through {@link ToolInvoker} (so policy, approval and events are enforced) and can delegate child
 * tasks through {@link TaskService}. The final answer is a stable Markdown document, which makes
 * end to end tests reproducible without any API key or network access.
 */
@Component
public class DeterministicAgentRuntime implements AgentRuntime {

    public static final String FRAMEWORK = AgentFrameworkNames.DETERMINISTIC;

    private static final Logger log = LoggerFactory.getLogger(DeterministicAgentRuntime.class);
    private static final int MAX_STEPS = 12;

    private final ObjectProvider<ToolInvoker> toolInvoker;
    private final ObjectProvider<TaskService> taskService;

    public DeterministicAgentRuntime(ObjectProvider<ToolInvoker> toolInvoker,
            ObjectProvider<TaskService> taskService) {
        this.toolInvoker = toolInvoker;
        this.taskService = taskService;
    }

    @Override
    public String framework() {
        return FRAMEWORK;
    }

    @Override
    public Flux<AgentRuntimeEvent> stream(AgentExecutionContext context) {
        return Flux.defer(() -> {
            RunScratch scratch = new RunScratch();
            Plan plan = Plan.from(context);
            List<AgentRuntimeEvent> planning = new ArrayList<>();
            planning.add(new AgentRuntimeEvent.Planned(
                    "按 " + plan.steps().size() + " 个步骤执行并汇总结果", plan.steps()));
            int stepIndex = 0;
            for (String step : plan.steps()) {
                String stepId = "step-" + (++stepIndex);
                planning.add(new AgentRuntimeEvent.StepStarted(stepId, step, stepIndex));
                planning.add(new AgentRuntimeEvent.Reasoning(step));
                planning.add(new AgentRuntimeEvent.StepCompleted(stepId, step, stepIndex));
            }
            Flux<AgentRuntimeEvent> preparation = Flux.fromIterable(planning);
            Flux<AgentRuntimeEvent> tools = Flux.fromIterable(plan.toolCalls())
                    .concatMap(call -> invokeTool(context, call, scratch));
            Flux<AgentRuntimeEvent> delegated = delegate(context, plan, scratch);
            Flux<AgentRuntimeEvent> text = Flux.defer(() -> {
                String output = render(context, plan, scratch);
                return Flux.just(new AgentRuntimeEvent.TextDelta(output),
                        new AgentRuntimeEvent.Completed(output));
            });
            Flux<AgentRuntimeEvent> body = Flux.concat(preparation, tools, delegated, text);
            return body.onErrorResume(error -> {
                log.warn("Deterministic run {} failed: {}", context.runId(), error.toString());
                return Flux.just(new AgentRuntimeEvent.Failed(messageOf(error)));
            });
        });
    }

    @Override
    public Mono<AgentRunResult> execute(AgentExecutionContext context) {
        return stream(context).collectList()
                .map(events -> AgentRuntimeSupport.toResult(FRAMEWORK, context, events));
    }

    @Override
    public Mono<Void> cancel(String runId) {
        // Deterministic runs hold no external resources; cancellation is cooperative by nature.
        return Mono.empty();
    }

    @Override
    public Mono<Void> resume(String runId, AgentResumeCommand command) {
        // Nothing to resume: the deterministic runtime never suspends.
        return Mono.empty();
    }

    private Flux<AgentRuntimeEvent> invokeTool(AgentExecutionContext context, ToolCall call,
            RunScratch scratch) {
        ToolInvoker invoker = toolInvoker.getIfAvailable();
        if (invoker == null) {
            scratch.notes.add(call.toolId() + ": tool runtime unavailable");
            return Flux.empty();
        }
        AgentRuntimeEvent.ToolStarted started = new AgentRuntimeEvent.ToolStarted(call.toolId(),
                call.callId(), call.arguments());
        long begin = System.nanoTime();
        ToolInvocation invocation = new ToolInvocation(call.toolId(), call.arguments(),
                AgentRuntimeSupport.toolContext(context), null);
        Mono<AgentRuntimeEvent> finished = Mono.defer(() -> invoker.invoke(invocation))
                .map(result -> toToolCompleted(call, context, result, begin, scratch))
                .onErrorResume(error -> {
                    long duration = elapsedMs(begin);
                    scratch.toolResults.add(new ToolRecord(call.toolId(), false,
                            "ERROR: " + messageOf(error), duration));
                    return Mono.just(new AgentRuntimeEvent.ToolCompleted(call.toolId(),
                            call.callId(), "ERROR: " + messageOf(error), duration));
                });
        return Flux.concat(Mono.just(started), finished);
    }

    private AgentRuntimeEvent toToolCompleted(ToolCall call, AgentExecutionContext context,
            ToolExecutionResult result, long begin, RunScratch scratch) {
        long duration = elapsedMs(begin);
        Object output = result.success() ? result.output()
                : (result.error() == null ? "ERROR" : result.error());
        scratch.toolResults.add(new ToolRecord(call.toolId(), result.success(),
                String.valueOf(output), duration));
        return new AgentRuntimeEvent.ToolCompleted(call.toolId(), call.callId(), output, duration);
    }

    private Flux<AgentRuntimeEvent> delegate(AgentExecutionContext context, Plan plan,
            RunScratch scratch) {
        if (!plan.orchestrate() || plan.delegations().isEmpty()) {
            return Flux.empty();
        }
        TaskService service = taskService.getIfAvailable();
        if (service == null) {
            scratch.notes.add("delegation skipped: task runtime unavailable");
            return Flux.empty();
        }
        String parentTaskId = context.taskId();
        if (Texts.isBlank(parentTaskId)) {
            parentTaskId = "task_" + Ids.newId("delegation");
        }
        String agentId = AgentRuntimeSupport.agentId(context);
        String baseTaskId = parentTaskId;
        return Flux.fromIterable(plan.delegations()).concatMap(delegation -> {
            Map<String, Object> childContext = new LinkedHashMap<>();
            childContext.put("delegated", true);
            childContext.put("parentAgentId", agentId);
            childContext.put("parentRunId", context.runId() == null ? "" : context.runId());
            childContext.put("role", delegation.role());
            childContext.put("orchestrate", false);
            SubmitTaskCommand command = new SubmitTaskCommand(context.userId(),
                    context.botId(), context.conversationId(), baseTaskId, delegation.goal(),
                    TaskPriority.NORMAL, FRAMEWORK,
                    "delegate:" + baseTaskId + ":" + Ids.newId("child"), childContext);
            return service.submit(command)
                    .map(task -> {
                        scratch.delegated.add(new DelegatedRecord(task.taskId(), delegation.goal()));
                        return (AgentRuntimeEvent) new AgentRuntimeEvent.Delegated(task.taskId(),
                                agentId, delegation.goal());
                    })
                    .onErrorResume(error -> {
                        scratch.notes.add("delegation failed: " + messageOf(error));
                        return Mono.just(new AgentRuntimeEvent.Thinking(
                                "delegation failed: " + messageOf(error)));
                    });
        });
    }

    private String render(AgentExecutionContext context, Plan plan, RunScratch scratch) {
        StringBuilder answer = new StringBuilder();
        answer.append("# Result\n\n");
        String goal = AgentRuntimeSupport.firstLine(context.goal());
        answer.append("Deterministic run for goal: ").append(goal.isBlank() ? "(empty goal)" : goal)
                .append("\n\n");
        answer.append("## Agent\n");
        answer.append("- name: ").append(AgentRuntimeSupport.agentName(context)).append('\n');
        answer.append("- id: ").append(AgentRuntimeSupport.agentId(context)).append('\n');
        if (context.agent() != null && !Texts.isBlank(context.agent().role())) {
            answer.append("- role: ").append(context.agent().role()).append('\n');
        }
        answer.append("- framework: ").append(FRAMEWORK).append('\n');
        answer.append("- task: ").append(AgentRuntimeSupport.nullSafe(context.taskId())).append('\n');
        answer.append("\n## Plan\n");
        if (plan.steps().isEmpty()) {
            answer.append("1. Execute the goal directly.\n");
        } else {
            for (int i = 0; i < plan.steps().size(); i++) {
                answer.append(i + 1).append(". ").append(plan.steps().get(i)).append('\n');
            }
        }
        answer.append("\n## Tool results\n");
        if (scratch.toolResults.isEmpty()) {
            answer.append("No tools were invoked.\n");
        } else {
            for (ToolRecord record : scratch.toolResults) {
                answer.append("- ").append(record.success() ? "OK" : "FAILED").append(" `")
                        .append(record.toolId()).append("`: ")
                        .append(Texts.truncate(record.output(), 800)).append('\n');
            }
        }
        if (!scratch.delegated.isEmpty()) {
            answer.append("\n## Delegated tasks\n");
            for (DelegatedRecord record : scratch.delegated) {
                answer.append("- ").append(record.taskId()).append(" -> ")
                        .append(Texts.truncate(record.goal(), 200)).append('\n');
            }
        }
        Object resumeFrom = context.metadata().get("resumeFromStep");
        if (resumeFrom instanceof Number step) {
            answer.append("\n## Recovery\n");
            answer.append("- resumed from step ").append(step.intValue()).append('\n');
            Object completedSteps = context.metadata().get("completedSteps");
            if (completedSteps != null) {
                answer.append("- already completed: ").append(completedSteps).append('\n');
            }
        }
        if (!scratch.notes.isEmpty()) {
            answer.append("\n## Notes\n");
            for (String note : scratch.notes) {
                answer.append("- ").append(note).append('\n');
            }
        }
        answer.append("\n## Answer\n");
        answer.append("Executed ").append(plan.steps().size()).append(" step(s) deterministically");
        if (!plan.toolCalls().isEmpty()) {
            answer.append(" with ").append(scratch.toolResults.size()).append(" tool result(s)");
        }
        answer.append(". Goal: ").append(Texts.truncate(context.goal(), 1200)).append('\n');
        return answer.toString();
    }

    private static long elapsedMs(long beginNanos) {
        return Math.max(0, (System.nanoTime() - beginNanos) / 1_000_000L);
    }

    private static String messageOf(Throwable error) {
        if (error == null) {
            return "unknown error";
        }
        String message = error.getMessage();
        return Texts.isBlank(message) ? error.getClass().getSimpleName() : message;
    }

    /** Mutable per-subscription scratch space (no shared state between concurrent runs). */
    private static final class RunScratch {
        private final List<ToolRecord> toolResults = new ArrayList<>();
        private final List<DelegatedRecord> delegated = new ArrayList<>();
        private final List<String> notes = new ArrayList<>();
    }

    private record ToolRecord(String toolId, boolean success, String output, long durationMs) {
    }

    private record DelegatedRecord(String taskId, String goal) {
    }

    /** One parsed tool invocation. */
    private record ToolCall(String toolId, Map<String, Object> arguments, String callId) {
        static ToolCall of(String toolId, Map<String, Object> arguments) {
            return new ToolCall(toolId, arguments == null ? Map.of() : Map.copyOf(arguments),
                    "call_" + Ids.newId(toolId.replace('.', '_')));
        }
    }

    /** One parsed delegation request. */
    private record Delegation(String role, String goal) {
    }

    /** Deterministic decomposition of a goal: steps, tool calls and optional child tasks. */
    private record Plan(List<String> steps, List<ToolCall> toolCalls, List<Delegation> delegations,
            boolean orchestrate) {

        static Plan from(AgentExecutionContext context) {
            List<String> steps = new ArrayList<>();
            List<ToolCall> toolCalls = new ArrayList<>();
            List<Delegation> delegations = new ArrayList<>();
            for (String rawLine : Texts.splitLines(context.goal())) {
                String line = stripMarkers(rawLine);
                if (line.isEmpty()) {
                    continue;
                }
                ToolCall parsed = parseToolLine(line);
                if (parsed != null) {
                    toolCalls.add(parsed);
                    continue;
                }
                if (steps.size() < MAX_STEPS) {
                    steps.add(line);
                }
            }
            readConfiguredTools(context, toolCalls);
            boolean orchestrate = AgentRuntimeSupport.flag(context, "orchestrate");
            readConfiguredDelegations(context, delegations);
            if (orchestrate && delegations.isEmpty()) {
                for (String step : steps) {
                    if (delegations.size() >= MAX_STEPS) {
                        break;
                    }
                    delegations.add(new Delegation("worker-" + (delegations.size() + 1), step));
                }
            }
            if (steps.isEmpty() && !orchestrate) {
                String goal = AgentRuntimeSupport.firstLine(context.goal());
                steps.add(goal.isBlank() ? "Execute the goal." : goal);
            }
            return new Plan(List.copyOf(steps), List.copyOf(toolCalls), List.copyOf(delegations),
                    orchestrate);
        }

        private static void readConfiguredTools(AgentExecutionContext context,
                List<ToolCall> toolCalls) {
            Object configured = context.metadata().get("tools");
            if (configured instanceof List<?> list) {
                for (Object entry : list) {
                    if (entry instanceof Map<?, ?> map) {
                        Object toolId = map.get("toolId");
                        if (toolId == null) {
                            toolId = map.get("tool");
                        }
                        if (toolId != null) {
                            toolCalls.add(ToolCall.of(String.valueOf(toolId),
                                    argumentsOf(map.get("arguments"))));
                        }
                    } else if (entry instanceof String text && !text.isBlank()) {
                        ToolCall parsed = parseToolLine(text.strip());
                        if (parsed != null) {
                            toolCalls.add(parsed);
                        }
                    }
                }
            }
        }

        private static void readConfiguredDelegations(AgentExecutionContext context,
                List<Delegation> delegations) {
            Object configured = context.metadata().get("delegations");
            if (configured instanceof List<?> list) {
                for (Object entry : list) {
                    if (entry instanceof Map<?, ?> map && map.get("goal") != null) {
                        Object role = map.get("role");
                        delegations.add(new Delegation(
                                role == null ? "worker-" + (delegations.size() + 1)
                                        : String.valueOf(role),
                                String.valueOf(map.get("goal"))));
                    } else if (entry instanceof String text && !text.isBlank()) {
                        delegations.add(new Delegation(
                                "worker-" + (delegations.size() + 1), text.strip()));
                    }
                }
            }
        }

        private static Map<String, Object> argumentsOf(Object value) {
            if (value instanceof Map<?, ?> map) {
                Map<String, Object> result = new LinkedHashMap<>();
                map.forEach((key, entry) -> result.put(String.valueOf(key), entry));
                return result;
            }
            if (value instanceof String text && !text.isBlank()) {
                return AgentRuntimeSupport.parseObject(text);
            }
            return Map.of();
        }

        private static ToolCall parseToolLine(String line) {
            String lower = line.toLowerCase(Locale.ROOT);
            String prefix = null;
            for (String candidate : List.of("tool:", "tool：", "use_tool:", "调用工具:")) {
                if (lower.startsWith(candidate)) {
                    prefix = candidate;
                    break;
                }
            }
            if (prefix == null) {
                return null;
            }
            String rest = line.substring(prefix.length()).strip();
            if (rest.isEmpty()) {
                return null;
            }
            int brace = rest.indexOf('{');
            String toolId = brace < 0 ? rest : rest.substring(0, brace).strip();
            String arguments = brace < 0 ? "" : rest.substring(brace);
            if (toolId.isEmpty()) {
                return null;
            }
            return ToolCall.of(toolId, AgentRuntimeSupport.parseObject(arguments));
        }

        private static String stripMarkers(String rawLine) {
            String line = rawLine.strip();
            line = line.replaceFirst("^#{1,6}\\s*", "");
            line = line.replaceFirst("^[-*+\\u2022]\\s+", "");
            line = line.replaceFirst("^\\d+[.)]\\s+", "");
            line = line.replaceFirst("(?i)^(step|步骤)\\s*\\d+\\s*[:：-]?\\s*", "");
            return line.strip();
        }
    }
}
