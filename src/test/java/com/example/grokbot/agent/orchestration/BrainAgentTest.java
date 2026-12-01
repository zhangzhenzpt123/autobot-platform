package com.example.grokbot.agent.orchestration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.example.grokbot.agent.domain.AgentRuntimeEvent;
import com.example.grokbot.agent.runtime.LlmGateway;
import com.example.grokbot.agent.support.TestFixtures;
import com.example.grokbot.agent.support.TestFixtures.FakeTaskService;
import com.example.grokbot.common.enums.TaskStatus;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;

class BrainAgentTest {

    private static final String PLAN_JSON = "{\"subtasks\":[{\"role\":\"researcher\","
            + "\"goal\":\"find sources\",\"dependsOn\":[]},{\"role\":\"writer\","
            + "\"goal\":\"write summary\",\"dependsOn\":[0]}],\"parallel\":true,"
            + "\"rationale\":\"split work\"}";

    private static LlmGateway gateway() {
        return new LlmGateway() {
            @Override
            public Mono<LlmResponse> complete(LlmRequest request) {
                String system = request.systemPrompt() == null ? "" : request.systemPrompt();
                String content = system.contains(BrainAgent.PLANNER_MARKER) ? PLAN_JSON
                        : "## Result\n\nmerged child results\n";
                return Mono.just(new LlmResponse(content, "fake", Map.of()));
            }

            @Override
            public Flux<String> stream(LlmRequest request) {
                return complete(request).map(LlmResponse::content).flux();
            }

            @Override
            public String provider() {
                return "fake";
            }

            @Override
            public boolean available() {
                return true;
            }
        };
    }

    @Test
    void planParsesLlmJson() {
        BrainAgent brain = new BrainAgent(TestFixtures.provider(gateway()),
                TestFixtures.emptyProvider(), TestFixtures.properties());

        OrchestrationPlan plan = brain.plan(TestFixtures.context("research and write"))
                .block(Duration.ofSeconds(5));

        assertEquals(2, plan.subtasks().size());
        assertEquals("find sources", plan.subtasks().get(0).goal());
    }

    @Test
    void planFallsBackToDeterministicDecompositionWithoutGateway() {
        BrainAgent brain = new BrainAgent(TestFixtures.emptyProvider(),
                TestFixtures.emptyProvider(), TestFixtures.properties());

        OrchestrationPlan plan = brain.plan(TestFixtures.context("line one\nline two"))
                .block(Duration.ofSeconds(5));

        assertEquals(2, plan.subtasks().size());
    }

    @Test
    void orchestrateDelegatesChildrenAndReportsWaitingChildren() {
        FakeTaskService taskService = new FakeTaskService();
        BrainAgent brain = new BrainAgent(TestFixtures.provider(gateway()),
                TestFixtures.provider(taskService), TestFixtures.properties());

        StepVerifier.create(brain.orchestrate(TestFixtures.context("research and write")))
                .expectNextMatches(event -> event instanceof AgentRuntimeEvent.Thinking thinking
                        && thinking.content().contains("Planned 2"))
                .expectNextMatches(event -> event instanceof AgentRuntimeEvent.Delegated delegated
                        && delegated.childTaskId().equals("child-1")
                        && delegated.goal().equals("find sources"))
                .expectNextMatches(event -> event instanceof AgentRuntimeEvent.Delegated delegated
                        && delegated.childTaskId().equals("child-2"))
                .expectNextMatches(event -> event instanceof AgentRuntimeEvent.Completed completed
                        && String.valueOf(completed.result()).contains("WAITING_CHILDREN"))
                .expectComplete()
                .verify(Duration.ofSeconds(5));

        assertEquals(2, taskService.submitted.size());
        assertEquals("task-1", taskService.submitted.get(0).parentTaskId());
        assertEquals("researcher", taskService.submitted.get(0).context().get("role"));
        assertEquals(Boolean.FALSE, taskService.submitted.get(0).context().get("orchestrate"));
    }

    @Test
    void orchestrateWithoutTaskRuntimeStillCompletes() {
        BrainAgent brain = new BrainAgent(TestFixtures.provider(gateway()),
                TestFixtures.emptyProvider(), TestFixtures.properties());

        StepVerifier.create(brain.orchestrate(TestFixtures.context("research and write")))
                .expectNextMatches(event -> event instanceof AgentRuntimeEvent.Thinking)
                .expectNextMatches(event -> event instanceof AgentRuntimeEvent.Completed completed
                        && String.valueOf(completed.result())
                                .contains("Task runtime unavailable"))
                .expectComplete()
                .verify(Duration.ofSeconds(5));
    }

    @Test
    void aggregateChildrenUsesSynthesizer() {
        FakeTaskService taskService = new FakeTaskService();
        taskService.children(List.of(
                TestFixtures.task("child-1", "task-1", TaskStatus.SUCCEEDED, "found sources"),
                TestFixtures.task("child-2", "task-1", TaskStatus.SUCCEEDED, "wrote summary")));
        BrainAgent brain = new BrainAgent(TestFixtures.provider(gateway()),
                TestFixtures.provider(taskService), TestFixtures.properties());

        String answer = brain.aggregateChildren("task-1").block(Duration.ofSeconds(5));

        assertTrue(answer.contains("merged child results"));
    }

    @Test
    void aggregateChildrenWithoutTaskRuntimeReturnsEmpty() {
        BrainAgent brain = new BrainAgent(TestFixtures.provider(gateway()),
                TestFixtures.emptyProvider(), TestFixtures.properties());

        assertEquals("", brain.aggregateChildren("task-1").block(Duration.ofSeconds(5)));
    }
}
