package com.example.grokbot.agent.runtime.springai;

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
import com.example.grokbot.infrastructure.model.springai.SpringAiModelFactory;
import com.example.grokbot.usage.TokenUsage;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.Test;
import reactor.test.StepVerifier;

class SpringAiAgentRuntimeTest {

    private SpringAiAgentRuntime runtime() {
        AutoBotProperties properties = TestFixtures.properties();
        return new SpringAiAgentRuntime(properties, new SpringAiModelFactory(new LlmSettingsService(properties)),
                TestFixtures.emptyProvider(), TestFixtures.emptyProvider());
    }

    @Test
    void deterministicChatModelDrivesTheChatClientPipeline() {
        SpringAiAgentRuntime runtime = runtime();
        AgentExecutionContext context = TestFixtures.context("Draft the weekly update");

        StepVerifier.create(runtime.stream(context))
                .thenConsumeWhile(event -> !(event instanceof AgentRuntimeEvent.Completed))
                .expectNextMatches(event -> event instanceof AgentRuntimeEvent.Completed completed
                        && String.valueOf(completed.result()).contains("Deterministic Spring AI"))
                .expectComplete()
                .verify(Duration.ofSeconds(10));
    }

    @Test
    void reportsTokenUsageForEachModelCall() {
        List<AgentRuntimeEvent> events = runtime()
                .stream(TestFixtures.context("Write a plan"))
                .collectList()
                .block(Duration.ofSeconds(10));

        List<TokenUsage> usages = events.stream()
                .filter(AgentRuntimeEvent.UsageReported.class::isInstance)
                .map(event -> ((AgentRuntimeEvent.UsageReported) event).usage())
                .toList();

        assertFalse(usages.isEmpty());
        TokenUsage usage = usages.get(0);
        assertTrue(usage.promptTokens() > 0);
        assertTrue(usage.totalTokens() > 0);
        assertTrue(usage.estimated());
        assertEquals("agent:spring-ai", usage.source());
        assertEquals("spring-ai", usage.provider());
    }

    @Test
    void executeReturnsCompletedResultWithFullText() {
        SpringAiAgentRuntime runtime = runtime();
        AgentExecutionContext context = TestFixtures.context("Review the budget");

        AgentRunResult result = runtime.execute(context).block(Duration.ofSeconds(10));

        assertEquals(RunStatus.COMPLETED, result.status());
        assertEquals("spring-ai", result.framework());
        assertFalse(result.output().isBlank());
        assertTrue(result.output().contains("Review the budget"));
    }

    @Test
    void cancelAndResumeAreNoOps() {
        SpringAiAgentRuntime runtime = runtime();
        StepVerifier.create(runtime.cancel("run-1")).verifyComplete();
        StepVerifier.create(runtime.resume("run-1",
                new com.example.grokbot.agent.domain.AgentResumeCommand("run-1", "approval-1",
                        com.example.grokbot.common.enums.ApprovalDecision.ALLOW_ONCE, null)))
                .verifyComplete();
        StepVerifier.create(runtime.healthy()).expectNext(true).verifyComplete();
    }

    @Test
    void deterministicChatModelIsStable() {
        DeterministicChatModel model = new DeterministicChatModel("test-model");
        org.springframework.ai.chat.prompt.Prompt prompt = new org.springframework.ai.chat.prompt.Prompt(
                new org.springframework.ai.chat.messages.UserMessage("hello deterministic"));

        String first = model.call(prompt).getResult().getOutput().getText();
        String second = model.call(prompt).getResult().getOutput().getText();

        assertEquals(first, second);
        assertTrue(first.contains("hello deterministic"));
        assertEquals("test-model", model.getOptions().getModel());
    }
}