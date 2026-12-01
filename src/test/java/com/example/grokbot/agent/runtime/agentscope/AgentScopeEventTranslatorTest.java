package com.example.grokbot.agent.runtime.agentscope;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.example.grokbot.agent.domain.AgentRuntimeEvent;
import io.agentscope.core.event.AgentEndEvent;
import io.agentscope.core.event.AgentResultEvent;
import io.agentscope.core.event.ExceedMaxItersEvent;
import io.agentscope.core.event.RequireUserConfirmEvent;
import io.agentscope.core.event.TextBlockDeltaEvent;
import io.agentscope.core.event.ToolCallStartEvent;
import io.agentscope.core.event.ToolResultEndEvent;
import io.agentscope.core.message.AssistantMessage;
import io.agentscope.core.message.ToolResultState;
import io.agentscope.core.message.ToolUseBlock;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class AgentScopeEventTranslatorTest {

    private final AgentScopeEventTranslator translator = new AgentScopeEventTranslator();

    @Test
    void translatesTextDeltaToGeneratedText() {
        List<AgentRuntimeEvent> events = translator.translate(
                new TextBlockDeltaEvent("reply-1", "block-1", "hello"));

        assertEquals(1, events.size());
        AgentRuntimeEvent.TextDelta delta = assertInstanceOf(AgentRuntimeEvent.TextDelta.class,
                events.get(0));
        assertEquals("hello", delta.content());
    }

    @Test
    void translatesToolLifecycle() {
        List<AgentRuntimeEvent> started = translator.translate(
                new ToolCallStartEvent("reply-1", "call-1", "fs_read"));
        AgentRuntimeEvent.ToolStarted toolStarted = assertInstanceOf(
                AgentRuntimeEvent.ToolStarted.class, started.get(0));
        assertEquals("fs_read", toolStarted.toolName());
        assertEquals("call-1", toolStarted.toolCallId());
        assertTrue(toolStarted.arguments().isEmpty());

        List<AgentRuntimeEvent> completed = translator.translate(
                new ToolResultEndEvent("reply-1", "call-1", "fs_read", ToolResultState.SUCCESS));
        AgentRuntimeEvent.ToolCompleted toolCompleted = assertInstanceOf(
                AgentRuntimeEvent.ToolCompleted.class, completed.get(0));
        assertEquals("fs_read", toolCompleted.toolName());
        assertEquals("success", toolCompleted.result());
        assertTrue(toolCompleted.durationMs() >= 0);
    }

    @Test
    void translatesRequireUserConfirmToApprovalRequired() {
        ToolUseBlock toolUse = new ToolUseBlock("call-1", "shell_exec", Map.of("command", "ls"));
        List<AgentRuntimeEvent> events = translator.translate(
                new RequireUserConfirmEvent("reply-1", List.of(toolUse)));

        AgentRuntimeEvent.ApprovalRequired approval = assertInstanceOf(
                AgentRuntimeEvent.ApprovalRequired.class, events.get(0));
        assertEquals("shell_exec", approval.toolName());
        assertTrue(approval.approvalId().contains("reply-1"));
    }

    @Test
    void translatesAgentResultToCompletedExactlyOnce() {
        List<AgentRuntimeEvent> events = translator.translate(
                new AgentResultEvent(new AssistantMessage("final answer")));
        AgentRuntimeEvent.Completed completed = assertInstanceOf(
                AgentRuntimeEvent.Completed.class, events.get(0));
        assertEquals("final answer", completed.result());

        assertTrue(translator.translate(new AgentEndEvent("reply-1")).isEmpty());
    }

    @Test
    void agentEndWithoutResultStillCompletes() {
        List<AgentRuntimeEvent> events = translator.translate(new AgentEndEvent("reply-1"));
        assertInstanceOf(AgentRuntimeEvent.Completed.class, events.get(0));
    }

    @Test
    void exceedMaxItersBecomesFailed() {
        List<AgentRuntimeEvent> events = translator.translate(
                new ExceedMaxItersEvent("reply-1", 4, 4));
        AgentRuntimeEvent.Failed failed = assertInstanceOf(AgentRuntimeEvent.Failed.class,
                events.get(0));
        assertTrue(failed.error().contains("max iterations"));
    }

    @Test
    void ignoresUnknownEvents() {
        assertTrue(translator.translate(null).isEmpty());
    }
}
