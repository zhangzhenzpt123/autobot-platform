package com.example.grokbot.agent.domain;

import java.util.List;
import java.util.Map;

/**
 * Fine grained runtime events. The business layer consumes only this sealed type; the
 * AgentScope / Spring AI adapters translate their native events into it.
 *
 * <p>The event vocabulary separates planning, reasoning, generated text, execution steps, tools
 * and delegation so the global message stream can render meaningful intermediate states instead of
 * collapsing everything into a single "thinking" event.
 */
public sealed interface AgentRuntimeEvent {

    /** Plan or execution outline produced before/while acting. */
    record Planned(String summary, List<String> steps) implements AgentRuntimeEvent {
        public Planned {
            steps = steps == null ? List.of() : List.copyOf(steps);
        }
    }

    /** Legacy generic thinking event, retained for adapters that cannot classify content. */
    record Thinking(String content) implements AgentRuntimeEvent {
    }

    /** Private chain-of-thought / reasoning summary (not a user-facing answer). */
    record Reasoning(String content) implements AgentRuntimeEvent {
    }

    /** Streamed user-facing generated text chunk. */
    record TextDelta(String content) implements AgentRuntimeEvent {
    }

    /** Start of one execution step (planning, tool phase, synthesis, ...). */
    record StepStarted(String stepId, String title, int index) implements AgentRuntimeEvent {
    }

    /** Successful completion of one execution step. */
    record StepCompleted(String stepId, String title, int index) implements AgentRuntimeEvent {
    }

    /** Failed execution step. */
    record StepFailed(String stepId, String title, int index, String error)
            implements AgentRuntimeEvent {
    }

    record ToolStarted(String toolName, String toolCallId, Map<String, Object> arguments)
            implements AgentRuntimeEvent {
        public ToolStarted {
            arguments = arguments == null ? Map.of() : Map.copyOf(arguments);
        }
    }

    record ToolCompleted(String toolName, String toolCallId, Object result, long durationMs)
            implements AgentRuntimeEvent {
    }

    record ToolFailed(String toolName, String toolCallId, String error, long durationMs)
            implements AgentRuntimeEvent {
    }

    record Delegated(String childTaskId, String agentId, String goal) implements AgentRuntimeEvent {
    }

    record ApprovalRequired(String approvalId, String toolName, String reason)
            implements AgentRuntimeEvent {
    }

    record Completed(Object result) implements AgentRuntimeEvent {
    }

    /**
     * Token accounting for one model call. Translated into a {@code TOKEN_USAGE} platform event by
     * the dispatcher and folded into the run usage so cost is observable per task and per model.
     */
    record UsageReported(com.example.grokbot.usage.TokenUsage usage)
            implements AgentRuntimeEvent {
        public UsageReported {
            java.util.Objects.requireNonNull(usage, "usage");
        }
    }

    record Failed(String error) implements AgentRuntimeEvent {
    }
}
