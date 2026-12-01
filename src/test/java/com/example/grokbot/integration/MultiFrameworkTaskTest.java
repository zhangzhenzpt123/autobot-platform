package com.example.grokbot.integration;

import static org.assertj.core.api.Assertions.assertThat;

import com.example.grokbot.agent.domain.AgentTask;
import com.example.grokbot.bot.domain.BotProfile;
import com.example.grokbot.common.enums.TaskStatus;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.web.reactive.function.client.WebClient;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.reactive.server.WebTestClient;

/**
 * Verifies that the SAME task can be executed by both real agent framework adapters in offline
 * (deterministic model) mode: AgentScope 2.0.4 and Spring AI 2.0.2.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"grokbot.agent.framework=deterministic", "grokbot.llm.provider=deterministic",
                "grokbot.task.poll-interval=100ms"})
@ActiveProfiles("test")
class MultiFrameworkTaskTest {

    private WebTestClient client;

    @LocalServerPort
    private int port;

    @org.junit.jupiter.api.BeforeEach
    void bindWebTestClient() {
        this.client = WebTestClient.bindToServer().baseUrl("http://localhost:" + port).build();
    }

    private WebClient rawClient() {
        return WebClient.builder().baseUrl("http://localhost:" + port).build();
    }

    @ParameterizedTest
    @ValueSource(strings = {"agentscope", "spring-ai", "deterministic"})
    void executesTaskWithEachAgentFramework(String framework) {
        BotProfile bot = client.post().uri("/v1/bots")
                .bodyValue(Map.of("name", "Bot " + framework, "role", "worker"))
                .exchange().expectStatus().isOk()
                .expectBody(BotProfile.class).returnResult().getResponseBody();

        AgentTask submitted = client.post().uri("/v1/bots/" + bot.botId() + "/tasks")
                .bodyValue(Map.of("goal", "Produce a one paragraph status update", "framework", framework))
                .exchange().expectStatus().isOk()
                .expectBody(AgentTask.class).returnResult().getResponseBody();

        AgentTask completed = awaitTask(submitted.taskId(), Duration.ofSeconds(40));
        assertThat(completed.status()).isEqualTo(TaskStatus.SUCCEEDED);
        assertThat(completed.resultSummary()).isNotBlank();
        assertThat(completed.framework()).isEqualTo(framework);

        List<String> events = rawClient().get()
                .uri("/v1/tasks/" + submitted.taskId() + "/events")
                .accept(org.springframework.http.MediaType.TEXT_EVENT_STREAM)
                .retrieve().bodyToFlux(String.class).take(3)
                .collectList().block(Duration.ofSeconds(10));
        assertThat(events).isNotEmpty();
    }

    private AgentTask awaitTask(String taskId, Duration timeout) {
        Instant deadline = Instant.now().plus(timeout);
        while (Instant.now().isBefore(deadline)) {
            AgentTask task = client.get().uri("/v1/tasks/" + taskId).exchange()
                    .expectStatus().isOk()
                    .expectBody(AgentTask.class).returnResult().getResponseBody();
            if (task != null && task.status().isTerminal()) {
                return task;
            }
            try {
                Thread.sleep(150);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException(e);
            }
        }
        throw new AssertionError("Task did not finish: " + taskId);
    }
}