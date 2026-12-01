package com.example.grokbot.agent.orchestration;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.example.grokbot.agent.domain.AgentExecutionContext;
import com.example.grokbot.agent.domain.AgentRuntimeEvent;
import com.example.grokbot.agent.runtime.impl.DefaultAgentRuntimeRegistry;
import com.example.grokbot.agent.runtime.impl.DeterministicAgentRuntime;
import com.example.grokbot.agent.support.TestFixtures;
import com.example.grokbot.agent.support.TestFixtures.FakeTaskService;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import reactor.test.StepVerifier;

class DefaultAgentOrchestratorTest {

    private DefaultAgentOrchestrator orchestrator(FakeTaskService taskService) {
        var properties = TestFixtures.properties();
        DefaultAgentRuntimeRegistry registry = new DefaultAgentRuntimeRegistry(
                List.of(new DeterministicAgentRuntime(TestFixtures.emptyProvider(),
                        TestFixtures.provider(taskService))), properties);
        WorkerAgent worker = new WorkerAgent(registry, TestFixtures.emptyProvider());
        BrainAgent brain = new BrainAgent(TestFixtures.emptyProvider(),
                TestFixtures.provider(taskService), properties);
        return new DefaultAgentOrchestrator(brain, worker);
    }

    @Test
    void routesToWorkerWithoutOrchestrateFlag() {
        FakeTaskService taskService = new FakeTaskService();
        DefaultAgentOrchestrator orchestrator = orchestrator(taskService);
        AgentExecutionContext context = TestFixtures.context("do the work");

        assertFalse(orchestrator.shouldOrchestrate(context));

        StepVerifier.create(orchestrator.stream(context))
                .thenConsumeWhile(event -> !(event instanceof AgentRuntimeEvent.Completed))
                .expectNextMatches(event -> event instanceof AgentRuntimeEvent.Completed)
                .expectComplete()
                .verify(Duration.ofSeconds(10));
    }

    @Test
    void routesToBrainWhenOrchestrateIsEnabled() {
        FakeTaskService taskService = new FakeTaskService();
        DefaultAgentOrchestrator orchestrator = orchestrator(taskService);
        AgentExecutionContext context = TestFixtures.context("research and write",
                Map.of("orchestrate", true));

        assertTrue(orchestrator.shouldOrchestrate(context));

        StepVerifier.create(orchestrator.stream(context))
                .thenConsumeWhile(event -> !(event instanceof AgentRuntimeEvent.Delegated))
                .expectNextMatches(event -> event instanceof AgentRuntimeEvent.Delegated)
                .thenConsumeWhile(event -> !(event instanceof AgentRuntimeEvent.Completed))
                .expectNextMatches(event -> event instanceof AgentRuntimeEvent.Completed completed
                        && String.valueOf(completed.result()).contains("WAITING_CHILDREN"))
                .expectComplete()
                .verify(Duration.ofSeconds(10));
    }

    @Test
    void executeAggregatesTerminalResult() {
        FakeTaskService taskService = new FakeTaskService();
        DefaultAgentOrchestrator orchestrator = orchestrator(taskService);

        var result = orchestrator.execute(TestFixtures.context("do the work"))
                .block(Duration.ofSeconds(10));

        assertInstanceOf(String.class, result.output());
        assertTrue(result.succeeded());
    }
}
