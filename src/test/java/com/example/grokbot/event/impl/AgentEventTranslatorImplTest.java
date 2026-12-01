package com.example.grokbot.event.impl;

import static org.assertj.core.api.Assertions.assertThat;

import com.example.grokbot.agent.domain.AgentRuntimeEvent;
import com.example.grokbot.common.enums.PlatformEventType;
import com.example.grokbot.event.EventPayloadKeys;
import java.time.Clock;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class AgentEventTranslatorImplTest {

    private final AgentEventTranslatorImpl translator = new AgentEventTranslatorImpl(
            Clock.systemUTC());

    @Test
    void mapsPlanningReasoningTextAndSteps() {
        assertThat(translate(new AgentRuntimeEvent.Planned("plan", List.of("a", "b")))
                .eventType()).isEqualTo(PlatformEventType.AGENT_PLANNED);
        assertThat(translate(new AgentRuntimeEvent.Reasoning("why"))
                .eventType()).isEqualTo(PlatformEventType.AGENT_REASONING);
        assertThat(translate(new AgentRuntimeEvent.TextDelta("answer"))
                .eventType()).isEqualTo(PlatformEventType.AGENT_TEXT);

        var stepStart = translate(new AgentRuntimeEvent.StepStarted("s1", "读取需求", 1));
        assertThat(stepStart.eventType()).isEqualTo(PlatformEventType.RUN_STEP_STARTED);
        assertThat(stepStart.payload()).containsEntry(EventPayloadKeys.STEP_ID, "s1")
                .containsEntry(EventPayloadKeys.STEP_TITLE, "读取需求");

        assertThat(translate(new AgentRuntimeEvent.StepCompleted("s1", "读取需求", 1))
                .eventType()).isEqualTo(PlatformEventType.RUN_STEP_COMPLETED);
        assertThat(translate(new AgentRuntimeEvent.StepFailed("s1", "读取需求", 1, "boom"))
                .eventType()).isEqualTo(PlatformEventType.RUN_STEP_FAILED);
    }

    @Test
    void mapsToolFailuresAndKeepsFailureDetails() {
        var event = translate(new AgentRuntimeEvent.ToolFailed("fs.read", "call-1", "denied", 12));
        assertThat(event.eventType()).isEqualTo(PlatformEventType.TOOL_FAILED);
        assertThat(event.payload()).containsEntry(EventPayloadKeys.TOOL_NAME, "fs.read")
                .containsEntry(EventPayloadKeys.ERROR, "denied")
                .containsEntry("durationMs", 12L);
    }

    private com.example.grokbot.event.domain.PlatformEvent translate(AgentRuntimeEvent event) {
        return translator.translate(event, "user-1", "bot-1", "task-1", "run-1", "agent-1",
                "parent-1");
    }
}
