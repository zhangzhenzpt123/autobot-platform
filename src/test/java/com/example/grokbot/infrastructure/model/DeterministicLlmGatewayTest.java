package com.example.grokbot.infrastructure.model;

import static org.assertj.core.api.Assertions.assertThat;

import com.example.grokbot.agent.runtime.LlmGateway;
import org.junit.jupiter.api.Test;
import reactor.test.StepVerifier;

class DeterministicLlmGatewayTest {

    private final DeterministicLlmGateway gateway = new DeterministicLlmGateway("test-model");

    @Test
    void plannerReturnsValidJsonPlan() {
        LlmGateway.LlmRequest request = LlmGateway.LlmRequest.of(
                "You are the ORCHESTRATION_PLANNER for a persistent agent platform",
                "Goal: launch the product\n1. research competitors\n2. draft the announcement");
        StepVerifier.create(gateway.complete(request))
                .assertNext(response -> {
                    assertThat(response.content()).contains("\"subtasks\"").contains("worker-1");
                    assertThat(response.usage()).containsKey("provider");
                })
                .verifyComplete();
    }

    @Test
    void reviewerFlagsDangerousCommands() {
        LlmGateway.LlmRequest safe = LlmGateway.LlmRequest.of("RISK_REVIEWER", "git status");
        LlmGateway.LlmRequest dangerous = LlmGateway.LlmRequest.of("RISK_REVIEWER", "rm -rf / --no-preserve-root");
        StepVerifier.create(gateway.complete(safe))
                .assertNext(response -> assertThat(response.content()).contains("\"requiresApproval\":false"))
                .verifyComplete();
        StepVerifier.create(gateway.complete(dangerous))
                .assertNext(response -> assertThat(response.content())
                        .contains("\"requiresApproval\":true").contains("CRITICAL"))
                .verifyComplete();
    }

    @Test
    void streamSplitsAnswerIntoChunks() {
        StepVerifier.create(gateway.stream(LlmGateway.LlmRequest.of("SYSTEM", "hello world")))
                .assertNext(chunk -> assertThat(chunk).isNotBlank())
                .thenConsumeWhile(chunk -> true)
                .verifyComplete();
    }
}
