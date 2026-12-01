package com.example.grokbot.task.support;

import com.example.grokbot.agent.domain.AgentRuntimeEvent;
import com.example.grokbot.agent.domain.AgentTask;
import com.example.grokbot.common.enums.PlatformEventType;
import com.example.grokbot.event.AgentEventTranslator;
import com.example.grokbot.event.EventPayloadKeys;
import com.example.grokbot.event.PlatformEventService;
import com.example.grokbot.event.domain.PlatformEvent;
import java.util.Map;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Mono;

/**
 * Publishes runtime events and task lifecycle events on the platform event stream.
 *
 * <p>Runtime events are translated by the shared {@link AgentEventTranslator} when the bean is
 * present. A deterministic fallback mapping keeps the task runtime usable in isolation (tests, or
 * a deployment that has not wired the event module yet).
 *
 * <p>Terminal runtime events ({@code Completed}/{@code Failed}) are deliberately not translated
 * here: the dispatcher emits the canonical {@code TASK_COMPLETED}/{@code TASK_FAILED} events with
 * the payload keys the chat and memory modules depend on.
 */
@Component
public class RuntimeEventPublisher {

    private final PlatformEventService eventService;
    private final ObjectProvider<AgentEventTranslator> translatorProvider;
    private final AgentEventTranslator translator;

    @Autowired
    public RuntimeEventPublisher(PlatformEventService eventService,
            ObjectProvider<AgentEventTranslator> translatorProvider) {
        this.eventService = eventService;
        this.translatorProvider = translatorProvider;
        this.translator = null;
    }

    /** Test friendly constructor with an explicit (possibly {@code null}) translator. */
    public RuntimeEventPublisher(PlatformEventService eventService, AgentEventTranslator translator) {
        this.eventService = eventService;
        this.translatorProvider = null;
        this.translator = translator;
    }

    /** Publishes one non terminal runtime event. */
    public Mono<Void> publishRuntime(AgentRuntimeEvent event, AgentTask task, String runId) {
        if (event instanceof AgentRuntimeEvent.Completed || event instanceof AgentRuntimeEvent.Failed) {
            return Mono.empty();
        }
        AgentEventTranslator resolved = resolveTranslator();
        if (resolved != null) {
            PlatformEvent translated = resolved.translate(event, task.userId(), task.botId(),
                    task.taskId(), runId, task.agentId(), task.parentTaskId());
            if (translated != null) {
                return eventService.publish(translated).then();
            }
        }
        return emit(task, runId, fallbackType(event), fallbackPayload(event));
    }

    /** Emits one task lifecycle event with the given payload. */
    public Mono<Void> emit(AgentTask task, String runId, PlatformEventType type,
            Map<String, Object> payload) {
        return eventService.emit(task.userId(), task.botId(), task.taskId(), runId,
                task.agentId(), task.parentTaskId(), type, payload).then();
    }

    private AgentEventTranslator resolveTranslator() {
        if (translator != null) {
            return translator;
        }
        return translatorProvider == null ? null : translatorProvider.getIfAvailable();
    }

    private static PlatformEventType fallbackType(AgentRuntimeEvent event) {
        if (event instanceof AgentRuntimeEvent.Planned) {
            return PlatformEventType.AGENT_PLANNED;
        }
        if (event instanceof AgentRuntimeEvent.Thinking) {
            return PlatformEventType.AGENT_THINKING;
        }
        if (event instanceof AgentRuntimeEvent.Reasoning) {
            return PlatformEventType.AGENT_REASONING;
        }
        if (event instanceof AgentRuntimeEvent.TextDelta) {
            return PlatformEventType.AGENT_TEXT;
        }
        if (event instanceof AgentRuntimeEvent.StepStarted) {
            return PlatformEventType.RUN_STEP_STARTED;
        }
        if (event instanceof AgentRuntimeEvent.StepCompleted) {
            return PlatformEventType.RUN_STEP_COMPLETED;
        }
        if (event instanceof AgentRuntimeEvent.StepFailed) {
            return PlatformEventType.RUN_STEP_FAILED;
        }
        if (event instanceof AgentRuntimeEvent.ToolStarted) {
            return PlatformEventType.TOOL_STARTED;
        }
        if (event instanceof AgentRuntimeEvent.ToolCompleted) {
            return PlatformEventType.TOOL_COMPLETED;
        }
        if (event instanceof AgentRuntimeEvent.ToolFailed) {
            return PlatformEventType.TOOL_FAILED;
        }
        if (event instanceof AgentRuntimeEvent.Delegated) {
            return PlatformEventType.AGENT_DELEGATED;
        }
        if (event instanceof AgentRuntimeEvent.ApprovalRequired) {
            return PlatformEventType.APPROVAL_REQUIRED;
        }
        if (event instanceof AgentRuntimeEvent.UsageReported) {
            return PlatformEventType.TOKEN_USAGE;
        }
        return PlatformEventType.AGENT_THINKING;
    }

    private static Map<String, Object> fallbackPayload(AgentRuntimeEvent event) {
        return switch (event) {
            case AgentRuntimeEvent.Planned planned -> TaskPayloads.payload(
                    "summary", planned.summary(), "steps", planned.steps());
            case AgentRuntimeEvent.Thinking thinking -> TaskPayloads.payload(
                    "content", thinking.content());
            case AgentRuntimeEvent.Reasoning reasoning -> TaskPayloads.payload(
                    "content", reasoning.content());
            case AgentRuntimeEvent.TextDelta delta -> TaskPayloads.payload(
                    "content", delta.content());
            case AgentRuntimeEvent.UsageReported reported -> reported.usage().toPayload();
            case AgentRuntimeEvent.StepStarted step -> TaskPayloads.payload(
                    EventPayloadKeys.STEP_ID, step.stepId(),
                    EventPayloadKeys.STEP_TITLE, step.title(),
                    EventPayloadKeys.STEP_INDEX, step.index());
            case AgentRuntimeEvent.StepCompleted step -> TaskPayloads.payload(
                    EventPayloadKeys.STEP_ID, step.stepId(),
                    EventPayloadKeys.STEP_TITLE, step.title(),
                    EventPayloadKeys.STEP_INDEX, step.index());
            case AgentRuntimeEvent.StepFailed step -> TaskPayloads.payload(
                    EventPayloadKeys.STEP_ID, step.stepId(),
                    EventPayloadKeys.STEP_TITLE, step.title(),
                    EventPayloadKeys.STEP_INDEX, step.index(),
                    EventPayloadKeys.ERROR, step.error());
            case AgentRuntimeEvent.ToolStarted started -> TaskPayloads.payload(
                    EventPayloadKeys.TOOL_NAME, started.toolName(),
                    "toolCallId", started.toolCallId(),
                    EventPayloadKeys.TOOL_ARGS, started.arguments());
            case AgentRuntimeEvent.ToolCompleted completed -> TaskPayloads.payload(
                    EventPayloadKeys.TOOL_NAME, completed.toolName(),
                    "toolCallId", completed.toolCallId(),
                    EventPayloadKeys.RESULT, completed.result(),
                    "durationMs", completed.durationMs());
            case AgentRuntimeEvent.ToolFailed failed -> TaskPayloads.payload(
                    EventPayloadKeys.TOOL_NAME, failed.toolName(),
                    "toolCallId", failed.toolCallId(),
                    EventPayloadKeys.ERROR, failed.error(),
                    "durationMs", failed.durationMs());
            case AgentRuntimeEvent.Delegated delegated -> TaskPayloads.payload(
                    EventPayloadKeys.CHILD_TASK_ID, delegated.childTaskId(),
                    EventPayloadKeys.AGENT_ID, delegated.agentId(),
                    EventPayloadKeys.GOAL, delegated.goal());
            case AgentRuntimeEvent.ApprovalRequired required -> TaskPayloads.payload(
                    EventPayloadKeys.APPROVAL_ID, required.approvalId(),
                    EventPayloadKeys.TOOL_NAME, required.toolName(),
                    EventPayloadKeys.REASON, required.reason());
            case AgentRuntimeEvent.Completed completed -> TaskPayloads.payload(
                    EventPayloadKeys.RESULT, completed.result());
            case AgentRuntimeEvent.Failed failed -> TaskPayloads.payload(
                    EventPayloadKeys.ERROR, failed.error());
        };
    }
}