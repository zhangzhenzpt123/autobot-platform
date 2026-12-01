package com.example.grokbot.agent.runtime.agentscope;

import com.example.grokbot.agent.domain.AgentRuntimeEvent;
import io.agentscope.core.event.AgentEndEvent;
import io.agentscope.core.event.AgentEvent;
import io.agentscope.core.event.AgentResultEvent;
import io.agentscope.core.event.AllToolsDeniedEvent;
import io.agentscope.core.event.ExceedMaxItersEvent;
import io.agentscope.core.event.RequireUserConfirmEvent;
import io.agentscope.core.event.TextBlockDeltaEvent;
import io.agentscope.core.event.ThinkingBlockDeltaEvent;
import io.agentscope.core.event.ToolCallStartEvent;
import io.agentscope.core.event.ToolResultEndEvent;
import io.agentscope.core.message.ToolUseBlock;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Translates native AgentScope {@link AgentEvent}s into the framework neutral
 * {@link AgentRuntimeEvent} platform contract.
 *
 * <p>One translator instance belongs to exactly one run: it tracks tool start timestamps for
 * durations and makes sure that a run emits at most one terminal event ({@code Completed} or
 * {@code Failed}).
 */
public final class AgentScopeEventTranslator {

    private final Map<String, Long> toolStartNanos = new ConcurrentHashMap<>();
    private final AtomicBoolean terminated = new AtomicBoolean(false);

    /** @return zero or one platform event for the given native event. */
    public List<AgentRuntimeEvent> translate(AgentEvent event) {
        if (event == null) {
            return List.of();
        }
        List<AgentRuntimeEvent> events = new ArrayList<>(1);
        if (event instanceof TextBlockDeltaEvent delta) {
            if (delta.getDelta() != null && !delta.getDelta().isEmpty()) {
                events.add(new AgentRuntimeEvent.TextDelta(delta.getDelta()));
            }
        } else if (event instanceof ThinkingBlockDeltaEvent delta) {
            if (delta.getDelta() != null && !delta.getDelta().isEmpty()) {
                events.add(new AgentRuntimeEvent.Reasoning(delta.getDelta()));
            }
        } else if (event instanceof ToolCallStartEvent call) {
            toolStartNanos.put(key(call.getToolCallId(), call.getToolCallName()),
                    System.nanoTime());
            events.add(new AgentRuntimeEvent.ToolStarted(call.getToolCallName(),
                    call.getToolCallId(), Map.of()));
        } else if (event instanceof ToolResultEndEvent result) {
            long duration = elapsed(key(result.getToolCallId(), result.getToolCallName()));
            Object state = result.getState() == null ? "unknown" : result.getState().getValue();
            String stateText = String.valueOf(state);
            if (stateText.equalsIgnoreCase("error") || stateText.equalsIgnoreCase("failed")
                    || stateText.equalsIgnoreCase("failure")) {
                events.add(new AgentRuntimeEvent.ToolFailed(result.getToolCallName(),
                        result.getToolCallId(), stateText, duration));
            } else {
                events.add(new AgentRuntimeEvent.ToolCompleted(result.getToolCallName(),
                        result.getToolCallId(), state, duration));
            }
        } else if (event instanceof RequireUserConfirmEvent confirm) {
            List<ToolUseBlock> calls = confirm.getToolCalls();
            String toolName = calls.isEmpty() || calls.get(0).getName() == null
                    ? "tool-confirmation" : calls.get(0).getName();
            events.add(new AgentRuntimeEvent.ApprovalRequired(
                    "approval_" + confirm.getReplyId(), toolName,
                    "User confirmation required for " + calls.size() + " tool call(s)"));
        } else if (event instanceof AgentResultEvent result) {
            if (terminated.compareAndSet(false, true)) {
                String text = result.getResult() == null ? "" : result.getResult().getTextContent();
                events.add(new AgentRuntimeEvent.Completed(text));
            }
        } else if (event instanceof AgentEndEvent) {
            if (terminated.compareAndSet(false, true)) {
                events.add(new AgentRuntimeEvent.Completed(""));
            }
        } else if (event instanceof ExceedMaxItersEvent exceeded) {
            if (terminated.compareAndSet(false, true)) {
                events.add(new AgentRuntimeEvent.Failed("Exceeded max iterations: "
                        + exceeded.getCurrentIter() + "/" + exceeded.getMaxIters()));
            }
        } else if (event instanceof AllToolsDeniedEvent denied) {
            if (terminated.compareAndSet(false, true)) {
                events.add(new AgentRuntimeEvent.Failed(
                        "All tool calls were denied (" + denied.getDeniedToolCalls().size() + ")"));
            }
        }
        return events;
    }

    /** Marks the run as terminated so a late native event cannot emit a second terminal event. */
    public void markTerminated() {
        terminated.set(true);
    }

    /** Registers a synthetic tool start (used when the framework omits the start event). */
    public void trackToolStart(String toolCallId, String toolName) {
        toolStartNanos.put(key(toolCallId, toolName), System.nanoTime());
    }

    private long elapsed(String key) {
        Long start = toolStartNanos.remove(key);
        return start == null ? 0 : Math.max(0, (System.nanoTime() - start) / 1_000_000L);
    }

    private static String key(String toolCallId, String toolName) {
        return (toolCallId == null ? "" : toolCallId) + "|" + (toolName == null ? "" : toolName);
    }
}
