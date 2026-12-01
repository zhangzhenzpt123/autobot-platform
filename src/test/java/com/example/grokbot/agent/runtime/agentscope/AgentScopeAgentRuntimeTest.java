package com.example.grokbot.agent.runtime.agentscope;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.example.grokbot.agent.domain.AgentExecutionContext;
import com.example.grokbot.agent.domain.AgentRunResult;
import com.example.grokbot.agent.domain.AgentRuntimeEvent;
import com.example.grokbot.agent.support.TestFixtures;
import com.example.grokbot.common.enums.RunStatus;
import com.example.grokbot.infrastructure.config.AutoBotProperties;
import com.example.grokbot.infrastructure.model.LlmSettingsService;
import com.example.grokbot.infrastructure.model.agentscope.AgentScopeModelFactory;
import com.example.grokbot.usage.TokenUsage;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.Test;
import reactor.test.StepVerifier;

class AgentScopeAgentRuntimeTest {

    private AgentScopeAgentRuntime runtime() {
        AutoBotProperties properties = TestFixtures.properties();
        properties.getAgent().setMaxIters(3);
        return new AgentScopeAgentRuntime(properties, new AgentScopeModelFactory(new LlmSettingsService(properties)),
                TestFixtures.emptyProvider(), TestFixtures.emptyProvider());
    }

    @Test
    void deterministicModelDrivesTheRealReactLoopEndToEnd() {
        AgentScopeAgentRuntime runtime = runtime();
        AgentExecutionContext context = TestFixtures.context("Summarise the release notes");

        StepVerifier.create(runtime.stream(context))
                .thenConsumeWhile(event -> !(event instanceof AgentRuntimeEvent.Completed))
                .expectNextMatches(event -> event instanceof AgentRuntimeEvent.Completed completed
                        && String.valueOf(completed.result()).contains("Deterministic AgentScope"))
                .expectComplete()
                .verify(Duration.ofSeconds(20));
    }

    @Test
    void reportsTokenUsageForEachModelCall() {
        List<AgentRuntimeEvent> events = runtime()
                .stream(TestFixtures.context("Write a plan"))
                .collectList()
                .block(Duration.ofSeconds(20));

        List<TokenUsage> usages = events.stream()
                .filter(AgentRuntimeEvent.UsageReported.class::isInstance)
                .map(event -> ((AgentRuntimeEvent.UsageReported) event).usage())
                .toList();

        assertFalse(usages.isEmpty());
        TokenUsage usage = usages.get(0);
        assertTrue(usage.promptTokens() > 0);
        assertTrue(usage.totalTokens() > 0);
        assertEquals("agent:agentscope", usage.source());
        assertEquals("agentscope", usage.provider());
    }

    @Test
    void executeReturnsCompletedWithOutput() {
        AgentScopeAgentRuntime runtime = runtime();
        AgentExecutionContext context = TestFixtures.context("Write a plan");

        AgentRunResult result = runtime.execute(context).block(Duration.ofSeconds(20));

        assertEquals(RunStatus.COMPLETED, result.status());
        assertEquals("agentscope", result.framework());
        assertFalse(result.output().isBlank());
        assertTrue(result.output().contains("Write a plan"));
    }

    @Test
    void cancelAndResumeAreSafeWithoutActiveRun() {
        AgentScopeAgentRuntime runtime = runtime();

        StepVerifier.create(runtime.cancel("missing-run")).verifyComplete();
        StepVerifier.create(runtime.resume("run-1",
                new com.example.grokbot.agent.domain.AgentResumeCommand("run-1", "approval-1",
                        com.example.grokbot.common.enums.ApprovalDecision.ALLOW_ONCE, null)))
                .verifyComplete();
    }

    @Test
    void healthyIsTrueOffline() {
        StepVerifier.create(runtime().healthy()).expectNext(true).verifyComplete();
    }
}