package com.example.grokbot.agent.runtime.springai;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.example.grokbot.agent.domain.AgentRuntimeEvent;
import com.example.grokbot.agent.support.TestFixtures;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

class PlatformToolCallbackTest {

    @Test
    void invokesPlatformToolAndEmitsLifecycleEvents() {
        TestFixtures.FakeToolInvoker invoker = new TestFixtures.FakeToolInvoker();
        List<AgentRuntimeEvent> events = new ArrayList<>();
        PlatformToolCallback callback = new PlatformToolCallback(
                TestFixtures.tool("fs.read"), invoker, TestFixtures.context("read a file"),
                events::add);

        String output = callback.call("{\"path\":\"/tmp/a.txt\"}");

        assertTrue(output.contains("/tmp/a.txt"));
        assertEquals("fs_read", callback.getToolDefinition().name());
        assertEquals(2, events.size());
        assertTrue(events.get(0) instanceof AgentRuntimeEvent.ToolStarted);
        assertTrue(events.get(1) instanceof AgentRuntimeEvent.ToolCompleted);
        assertEquals(1, invoker.invocations.size());
        assertEquals("user-1", invoker.invocations.get(0).context().userId());
    }

    @Test
    void invalidJsonInputFallsBackToEmptyArguments() {
        TestFixtures.FakeToolInvoker invoker = new TestFixtures.FakeToolInvoker();
        PlatformToolCallback callback = new PlatformToolCallback(
                TestFixtures.tool("fs.read"), invoker, TestFixtures.context("goal"), event -> {
                });

        String output = callback.call("not-json");

        assertTrue(output.contains("unknown"));
        assertTrue(invoker.invocations.get(0).arguments().isEmpty());
    }

    @Test
    void failingToolReturnsErrorTextAndFailedEvent() {
        com.example.grokbot.tool.ToolInvoker failing = new com.example.grokbot.tool.ToolInvoker() {
            @Override
            public reactor.core.publisher.Mono<com.example.grokbot.tool.domain.ToolExecutionResult>
                    invoke(com.example.grokbot.tool.domain.ToolInvocation invocation) {
                return reactor.core.publisher.Mono.error(new IllegalStateException("boom"));
            }

            @Override
            public reactor.core.publisher.Mono<com.example.grokbot.tool.domain.ToolExecutionResult>
                    resume(String approvalId,
                            com.example.grokbot.common.enums.ApprovalDecision decision) {
                return reactor.core.publisher.Mono.empty();
            }
        };
        List<AgentRuntimeEvent> events = new ArrayList<>();
        PlatformToolCallback callback = new PlatformToolCallback(
                TestFixtures.tool("fs.read"), failing, TestFixtures.context("goal"), events::add);

        String output = callback.call("{}");

        assertTrue(output.startsWith("ERROR:"));
        assertTrue(events.get(1) instanceof AgentRuntimeEvent.ToolFailed);
    }
}
