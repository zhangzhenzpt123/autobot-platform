package com.example.grokbot.event.impl;

import com.example.grokbot.agent.domain.AgentRuntimeEvent;
import com.example.grokbot.common.enums.PlatformEventType;
import com.example.grokbot.common.util.Ids;
import com.example.grokbot.event.AgentEventTranslator;
import com.example.grokbot.event.EventPayloadKeys;
import com.example.grokbot.event.domain.PlatformEvent;
import java.time.Clock;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.stereotype.Component;

/** Maps framework neutral runtime events into persisted platform events. */
@Component
public class AgentEventTranslatorImpl implements AgentEventTranslator {

    private final Clock clock;

    public AgentEventTranslatorImpl(Clock clock) {
        this.clock = clock;
    }

    @Override
    public PlatformEvent translate(AgentRuntimeEvent event, String userId, String botId, String taskId,
            String runId, String agentId, String parentAgentId) {
        PlatformEventType type;
        Map<String, Object> payload = new LinkedHashMap<>();
        if (event instanceof AgentRuntimeEvent.Planned planned) {
            type = PlatformEventType.AGENT_PLANNED;
            payload.put("summary", planned.summary());
            payload.put("steps", planned.steps());
        } else if (event instanceof AgentRuntimeEvent.Thinking thinking) {
            type = PlatformEventType.AGENT_THINKING;
            payload.put("content", thinking.content());
        } else if (event instanceof AgentRuntimeEvent.Reasoning reasoning) {
            type = PlatformEventType.AGENT_REASONING;
            payload.put("content", reasoning.content());
        } else if (event instanceof AgentRuntimeEvent.TextDelta delta) {
            type = PlatformEventType.AGENT_TEXT;
            payload.put("content", delta.content());
        } else if (event instanceof AgentRuntimeEvent.StepStarted step) {
            type = PlatformEventType.RUN_STEP_STARTED;
            payload.put(EventPayloadKeys.STEP_ID, step.stepId());
            payload.put(EventPayloadKeys.STEP_TITLE, step.title());
            payload.put(EventPayloadKeys.STEP_INDEX, step.index());
        } else if (event instanceof AgentRuntimeEvent.StepCompleted step) {
            type = PlatformEventType.RUN_STEP_COMPLETED;
            payload.put(EventPayloadKeys.STEP_ID, step.stepId());
            payload.put(EventPayloadKeys.STEP_TITLE, step.title());
            payload.put(EventPayloadKeys.STEP_INDEX, step.index());
        } else if (event instanceof AgentRuntimeEvent.StepFailed step) {
            type = PlatformEventType.RUN_STEP_FAILED;
            payload.put(EventPayloadKeys.STEP_ID, step.stepId());
            payload.put(EventPayloadKeys.STEP_TITLE, step.title());
            payload.put(EventPayloadKeys.STEP_INDEX, step.index());
            payload.put(EventPayloadKeys.ERROR, step.error());
        } else if (event instanceof AgentRuntimeEvent.ToolStarted started) {
            type = PlatformEventType.TOOL_STARTED;
            payload.put(EventPayloadKeys.TOOL_NAME, started.toolName());
            payload.put("toolCallId", started.toolCallId());
            payload.put(EventPayloadKeys.TOOL_ARGS, started.arguments());
        } else if (event instanceof AgentRuntimeEvent.ToolCompleted completed) {
            type = PlatformEventType.TOOL_COMPLETED;
            payload.put(EventPayloadKeys.TOOL_NAME, completed.toolName());
            payload.put("toolCallId", completed.toolCallId());
            payload.put(EventPayloadKeys.RESULT, completed.result());
            payload.put("durationMs", completed.durationMs());
        } else if (event instanceof AgentRuntimeEvent.ToolFailed failed) {
            type = PlatformEventType.TOOL_FAILED;
            payload.put(EventPayloadKeys.TOOL_NAME, failed.toolName());
            payload.put("toolCallId", failed.toolCallId());
            payload.put(EventPayloadKeys.ERROR, failed.error());
            payload.put("durationMs", failed.durationMs());
        } else if (event instanceof AgentRuntimeEvent.Delegated delegated) {
            type = PlatformEventType.AGENT_DELEGATED;
            payload.put(EventPayloadKeys.CHILD_TASK_ID, delegated.childTaskId());
            payload.put(EventPayloadKeys.AGENT_ID, delegated.agentId());
            payload.put(EventPayloadKeys.GOAL, delegated.goal());
        } else if (event instanceof AgentRuntimeEvent.ApprovalRequired required) {
            type = PlatformEventType.APPROVAL_REQUIRED;
            payload.put(EventPayloadKeys.APPROVAL_ID, required.approvalId());
            payload.put(EventPayloadKeys.TOOL_NAME, required.toolName());
            payload.put(EventPayloadKeys.REASON, required.reason());
        } else if (event instanceof AgentRuntimeEvent.Completed completed) {
            type = PlatformEventType.RUN_COMPLETED;
            payload.put(EventPayloadKeys.RESULT, completed.result());
        } else if (event instanceof AgentRuntimeEvent.Failed failed) {
            type = PlatformEventType.TASK_FAILED;
            payload.put(EventPayloadKeys.ERROR, failed.error());
        } else {
            type = PlatformEventType.AGENT_THINKING;
            payload.put("content", event.toString());
        }
        payload.put(EventPayloadKeys.USER_ID, userId);
        payload.put(EventPayloadKeys.BOT_ID, botId);
        return new PlatformEvent(Ids.eventId(), 0L, userId, botId, taskId, runId, agentId,
                parentAgentId, type, payload, Instant.now(clock));
    }

    @Override
    public Map<String, Object> encode(Object value) {
        if (value == null) {
            return Map.of();
        }
        if (value instanceof Map<?, ?> map) {
            Map<String, Object> result = new LinkedHashMap<>();
            map.forEach((key, val) -> result.put(String.valueOf(key), val));
            return result;
        }
        return Map.of("value", value);
    }
}
