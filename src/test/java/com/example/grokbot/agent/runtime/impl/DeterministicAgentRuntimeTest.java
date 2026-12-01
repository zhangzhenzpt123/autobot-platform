package com.example.grokbot.agent.runtime.impl;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.example.grokbot.agent.domain.AgentExecutionContext;
import com.example.grokbot.agent.domain.AgentRunResult;
import com.example.grokbot.agent.domain.AgentRuntimeEvent;
import com.example.grokbot.agent.support.TestFixtures;
import com.example.grokbot.agent.support.TestFixtures.FakeTaskService;
import com.example.grokbot.agent.support.TestFixtures.FakeToolInvoker;
import com.example.grokbot.common.enums.RunStatus;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import reactor.test.StepVerifier;

class DeterministicAgentRuntimeTest {

    @Test
    void streamsThinkingToolEventsAndCompletedMarkdown() {
        FakeToolInvoker toolInvoker = new FakeToolInvoker();
        DeterministicAgentRuntime runtime = new DeterministicAgentRuntime(
                TestFixtures.provider(toolInvoker), TestFixtures.emptyProvider());
        AgentExecutionContext context = TestFixtures.context(
                "Read the spec\ntool: fs.read {\"path\":\"/tmp/spec.md\"}\nSummarise it");

        StepVerifier.create(runtime.stream(context))
                .thenConsumeWhile(event -> !(event instanceof AgentRuntimeEvent.ToolStarted))
                .expectNextMatches(event -> event instanceof AgentRuntimeEvent.ToolStarted started
                        && started.toolName().equals("fs.read"))
                .expectNextMatches(event -> event instanceof AgentRuntimeEvent.ToolCompleted done
                        && done.toolName().equals("fs.read")
                        && String.valueOf(done.result()).contains("/tmp/spec.md"))
                .thenConsumeWhile(event -> !(event instanceof AgentRuntimeEvent.Completed))
                .expectNextMatches(event -> event instanceof AgentRuntimeEvent.Completed completed
                        && String.valueOf(completed.result()).contains("# Result")
                        && String.valueOf(completed.result()).contains("fs.read"))
                .expectComplete()
                .verify(Duration.ofSeconds(5));

        assertEquals(1, toolInvoker.invocations.size());
        assertEquals("user-1", toolInvoker.invocations.get(0).context().userId());
        assertEquals("bot-1", toolInvoker.invocations.get(0).context().botId());
        assertEquals("/tmp/spec.md", toolInvoker.invocations.get(0).arguments().get("path"));
    }

    @Test
    void executeReturnsCompletedResult() {
        DeterministicAgentRuntime runtime = new DeterministicAgentRuntime(
                TestFixtures.provider(new FakeToolInvoker()), TestFixtures.emptyProvider());
        AgentExecutionContext context = TestFixtures.context("Analyse the market");

        AgentRunResult result = runtime.execute(context).block(Duration.ofSeconds(5));

        assertEquals(RunStatus.COMPLETED, result.status());
        assertEquals(AgentFrameworkNamesHolder.FRAMEWORK, result.framework());
        assertEquals("run-1", result.runId());
        assertTrue(result.output().contains("Analyse the market"));
    }

    @Test
    void missingToolRuntimeIsReportedWithoutFailing() {
        DeterministicAgentRuntime runtime = new DeterministicAgentRuntime(
                TestFixtures.emptyProvider(), TestFixtures.emptyProvider());
        AgentExecutionContext context = TestFixtures.context(
                "Do work\ntool: fs.read {\"path\":\"/tmp/a\"}");

        StepVerifier.create(runtime.stream(context))
                .thenConsumeWhile(event -> !(event instanceof AgentRuntimeEvent.Completed))
                .expectNextMatches(event -> event instanceof AgentRuntimeEvent.Completed completed
                        && String.valueOf(completed.result()).contains("tool runtime unavailable"))
                .expectComplete()
                .verify(Duration.ofSeconds(5));
    }

    @Test
    void orchestrateFlagDelegatesChildrenThroughTaskService() {
        FakeTaskService taskService = new FakeTaskService();
        DeterministicAgentRuntime runtime = new DeterministicAgentRuntime(
                TestFixtures.emptyProvider(), TestFixtures.provider(taskService));
        AgentExecutionContext context = TestFixtures.context("Research A\nResearch B",
                Map.of("orchestrate", true));

        StepVerifier.create(runtime.stream(context))
                .thenConsumeWhile(event -> !(event instanceof AgentRuntimeEvent.Delegated))
                .expectNextMatches(event -> event instanceof AgentRuntimeEvent.Delegated delegated
                        && delegated.childTaskId().equals("child-1")
                        && delegated.goal().equals("Research A"))
                .expectNextMatches(event -> event instanceof AgentRuntimeEvent.Delegated delegated
                        && delegated.childTaskId().equals("child-2"))
                .thenConsumeWhile(event -> !(event instanceof AgentRuntimeEvent.Completed))
                .expectNextMatches(event -> event instanceof AgentRuntimeEvent.Completed completed
                        && String.valueOf(completed.result()).contains("Delegated tasks"))
                .expectComplete()
                .verify(Duration.ofSeconds(5));

        assertEquals(2, taskService.submitted.size());
        assertEquals("task-1", taskService.submitted.get(0).parentTaskId());
        assertEquals("deterministic", taskService.submitted.get(0).framework());
        assertFalse(taskService.submitted.get(0).goal().isBlank());
    }

    @Test
    void delegatesConfiguredToolsFromMetadata() {
        FakeToolInvoker invoker = new FakeToolInvoker();
        DeterministicAgentRuntime runtime = new DeterministicAgentRuntime(
                TestFixtures.provider(invoker), TestFixtures.emptyProvider());
        AgentExecutionContext context = TestFixtures.context("Do work", Map.of("tools",
                List.of(Map.of("toolId", "memory.search",
                        "arguments", Map.of("text", "launch plan")))));

        StepVerifier.create(runtime.stream(context))
                .thenConsumeWhile(event -> !(event instanceof AgentRuntimeEvent.ToolStarted))
                .expectNextMatches(event -> event instanceof AgentRuntimeEvent.ToolStarted started
                        && started.toolName().equals("memory.search"))
                .expectNextMatches(event -> event instanceof AgentRuntimeEvent.ToolCompleted)
                .thenConsumeWhile(event -> !(event instanceof AgentRuntimeEvent.Completed))
                .expectNextMatches(event -> event instanceof AgentRuntimeEvent.Completed)
                .expectComplete()
                .verify(Duration.ofSeconds(5));

        assertEquals(1, invoker.invocations.size());
        assertEquals("memory.search", invoker.invocations.get(0).toolId());
    }

    /** Keep the framework id assertion readable without leaking imports into every test. */
    private static final class AgentFrameworkNamesHolder {
        private static final String FRAMEWORK = DeterministicAgentRuntime.FRAMEWORK;
    }
}
