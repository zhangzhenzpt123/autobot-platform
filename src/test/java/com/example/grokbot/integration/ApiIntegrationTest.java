package com.example.grokbot.integration;

import static org.assertj.core.api.Assertions.assertThat;

import com.example.grokbot.agent.domain.AgentRun;
import com.example.grokbot.agent.domain.AgentTask;
import com.example.grokbot.approval.domain.ApprovalRequest;
import com.example.grokbot.artifact.domain.Artifact;
import com.example.grokbot.tool.domain.ToolExecutionResult;
import com.example.grokbot.bot.domain.BotProfile;
import com.example.grokbot.chat.domain.ChatMessage;
import com.example.grokbot.chat.domain.ChatTurnResult;
import com.example.grokbot.chat.domain.Conversation;
import com.example.grokbot.common.enums.TaskStatus;
import com.example.grokbot.common.util.PageResult;
import com.example.grokbot.memory.domain.AgentMemory;
import com.example.grokbot.sandbox.domain.CommandResult;
import com.example.grokbot.sandbox.domain.SandboxInstance;
import com.example.grokbot.skill.domain.SkillDefinition;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.web.reactive.function.client.WebClient;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.reactive.server.WebTestClient;

/**
 * End to end API test: boot the real application context (memory persistence, deterministic
 * agent runtime), create a bot, execute a task, stream SSE events, exercise chat, sandbox,
 * artifacts and skills.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"grokbot.agent.framework=deterministic", "grokbot.llm.provider=deterministic",
                "grokbot.task.poll-interval=100ms", "grokbot.routine.poll-interval=200ms"})
@ActiveProfiles("test")
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class ApiIntegrationTest {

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

    private static String botId;
    private static String conversationId;
    private static String taskId;
    private static String artifactId;

    @Test
    @Order(1)
    void systemInfoExposesBothAgentFrameworks() {
        Map<String, Object> info = client.get().uri("/v1/system/info").exchange()
                .expectStatus().isOk()
                .expectHeader().valueEquals("X-Content-Type-Options", "nosniff")
                .expectHeader().valueEquals("X-Frame-Options", "DENY")
                .expectBody(new ParameterizedTypeReference<Map<String, Object>>() {
                })
                .returnResult().getResponseBody();
        assertThat(info).isNotNull();
        @SuppressWarnings("unchecked")
        List<String> frameworks = (List<String>) info.get("agentFrameworks");
        assertThat(frameworks).contains("agentscope", "spring-ai", "deterministic");
        assertThat(info.get("persistence")).isEqualTo("memory");
        assertThat(info.get("authEnabled")).isEqualTo(false);
        assertThat(info.get("trustsUserIdHeader")).isEqualTo(true);
    }

    @Test
    @Order(2)
    void createsDurableBot() {
        BotProfile bot = client.post().uri("/v1/bots")
                .bodyValue(Map.of("name", "Research Bot", "role", "research",
                        "description", "Competitive research", "systemPrompt",
                        "You are a meticulous research agent.", "skillIds", List.of("competitor-research")))
                .exchange()
                .expectStatus().isOk()
                .expectBody(BotProfile.class)
                .returnResult().getResponseBody();
        assertThat(bot).isNotNull();
        assertThat(bot.botId()).startsWith("bot_");
        botId = bot.botId();
    }

    @Test
    @Order(3)
    void executesTaskWithSseEventsAndRuns() {
        AgentTask submitted = client.post().uri("/v1/bots/" + botId + "/tasks")
                .bodyValue(Map.of("goal", "Summarise the competitive landscape in three bullet points",
                        "priority", "HIGH"))
                .exchange()
                .expectStatus().isOk()
                .expectBody(AgentTask.class)
                .returnResult().getResponseBody();
        assertThat(submitted).isNotNull();
        taskId = submitted.taskId();

        AgentTask completed = awaitTask(taskId, TaskStatus.SUCCEEDED, Duration.ofSeconds(30));
        assertThat(completed.resultSummary()).isNotBlank();

        List<AgentRun> runs = client.get().uri("/v1/tasks/" + taskId + "/runs").exchange()
                .expectStatus().isOk()
                .expectBody(new ParameterizedTypeReference<PageResult<AgentRun>>() {
                })
                .returnResult().getResponseBody().items();
        assertThat(runs).isNotEmpty();

        List<String> events = rawClient().get().uri("/v1/tasks/" + taskId + "/events")
                .accept(org.springframework.http.MediaType.TEXT_EVENT_STREAM)
                .retrieve()
                .bodyToFlux(String.class)
                .take(3)
                .collectList()
                .block(Duration.ofSeconds(10));
        assertThat(events).isNotEmpty();
    }

    @Test
    @Order(4)
    void chatTriggersTaskAndPersistsAssistantReply() {
        Conversation conversation = client.post().uri("/v1/bots/" + botId + "/chats")
                .bodyValue(Map.of("title", "Research chat"))
                .exchange()
                .expectStatus().isOk()
                .expectBody(Conversation.class)
                .returnResult().getResponseBody();
        conversationId = conversation.conversationId();

        ChatTurnResult turn = client.post().uri("/v1/chats/" + conversationId + "/messages")
                .bodyValue(Map.of("content", "Prepare a short market update"))
                .exchange()
                .expectStatus().isOk()
                .expectBody(ChatTurnResult.class)
                .returnResult().getResponseBody();
        assertThat(turn.taskIds()).hasSize(1);
        String chatTaskId = turn.taskIds().get(0);
        awaitTask(chatTaskId, TaskStatus.SUCCEEDED, Duration.ofSeconds(30));

        await(Duration.ofSeconds(10), () -> {
            List<ChatMessage> messages = client.get()
                    .uri("/v1/chats/" + conversationId + "/messages")
                    .exchange()
                    .expectStatus().isOk()
                    .expectBody(new ParameterizedTypeReference<PageResult<ChatMessage>>() {
                    })
                    .returnResult().getResponseBody().items();
            return messages.stream().anyMatch(message -> "ASSISTANT".equals(message.role().name()));
        });
    }

    @Test
    @Order(5)
    void sandboxExecutesCommandsInJail() {
        SandboxInstance sandbox = client.post().uri("/v1/sandboxes")
                .bodyValue(Map.of())
                .exchange()
                .expectStatus().isOk()
                .expectBody(SandboxInstance.class)
                .returnResult().getResponseBody();
        CommandResult result = client.post().uri("/v1/sandboxes/" + sandbox.sandboxId() + "/commands")
                .bodyValue(Map.of("command", "echo grokbot-sandbox-ok"))
                .exchange()
                .expectStatus().isOk()
                .expectBody(CommandResult.class)
                .returnResult().getResponseBody();
        assertThat(result.exitCode()).isZero();
        assertThat(result.stdout()).contains("grokbot-sandbox-ok");

        client.delete().uri("/v1/sandboxes/" + sandbox.sandboxId()).exchange()
                .expectStatus().isOk();
    }

    @Test
    @Order(6)
    void artifactsRoundTrip() {
        byte[] content = "# Report\n\nGenerated by the integration test."
                .getBytes(StandardCharsets.UTF_8);
        Artifact artifact = client.post().uri("/v1/artifacts")
                .bodyValue(Map.of("name", "report.md", "mimeType", "text/markdown",
                        "type", "DOCUMENT", "base64Content", Base64.getEncoder().encodeToString(content)))
                .exchange()
                .expectStatus().isOk()
                .expectBody(Artifact.class)
                .returnResult().getResponseBody();
        artifactId = artifact.artifactId();
        byte[] downloaded = client.get().uri("/v1/artifacts/" + artifactId + "/content")
                .exchange()
                .expectStatus().isOk()
                .expectBody(byte[].class)
                .returnResult().getResponseBody();
        assertThat(new String(downloaded, StandardCharsets.UTF_8)).contains("Generated by the integration test");
    }

    @Test
    @Order(7)
    void skillsAreLoadedFromClasspath() {
        PageResult<SkillDefinition> skills = client.get().uri("/v1/skills").exchange()
                .expectStatus().isOk()
                .expectBody(new ParameterizedTypeReference<PageResult<SkillDefinition>>() {
                })
                .returnResult().getResponseBody();
        assertThat(skills.items()).isNotEmpty();
        assertThat(skills.items()).extracting(SkillDefinition::name).contains("competitor-research");
    }

    @Test
    @Order(8)
    void memoriesAreExtractedAsynchronously() {
        await(Duration.ofSeconds(15), () -> {
            var body = client.get().uri(uriBuilder -> uriBuilder.path("/v1/memories")
                            .queryParam("botId", botId)
                            .queryParam("text", "competitive landscape")
                            .build())
                    .exchange()
                    .expectStatus().isOk()
                    .expectBody(new ParameterizedTypeReference<PageResult<com.example.grokbot.memory.domain.AgentMemory>>() {
                    })
                    .returnResult().getResponseBody();
            return body != null && !body.items().isEmpty();
        });
    }

    @Test
    @Order(11)
    void skillDraftFromDemonstrationIsDisabledAndReviewable() {
        SkillDefinition draft = client.post().uri("/v1/skills/drafts")
                .bodyValue(Map.of(
                        "name", "Check invoice status",
                        "description", "Look up an invoice by id in the billing portal",
                        "steps", List.of(
                                Map.of("action", "navigate", "value", "https://billing.example.com"),
                                Map.of("action", "type", "selector", "#invoice-id", "value", "{{invoiceId}}"),
                                Map.of("action", "click", "selector", "#search-submit"),
                                Map.of("action", "extract", "selector", "#invoice-status",
                                        "note", "read the status text")),
                        "rules", List.of("Never change invoice state automatically")))
                .exchange()
                .expectStatus().isOk()
                .expectBody(SkillDefinition.class)
                .returnResult().getResponseBody();
        assertThat(draft).isNotNull();
        assertThat(draft.skillId()).isEqualTo("check-invoice-status-demonstrated");
        assertThat(draft.enabled()).isFalse();
        assertThat(draft.instructions()).contains("Workflow").contains("#search-submit");
        assertThat(draft.safetyPolicy()).containsEntry("requires_approval", true);
    }

    @Test
    @Order(9)
    void dangerousShellCommandIsDeniedByPolicy() {
        ToolExecutionResult result = client.post().uri("/v1/tools/shell.exec/invoke")
                .bodyValue(Map.of("arguments", Map.of("command", "rm -rf / --no-preserve-root")))
                .exchange()
                .expectStatus().isOk()
                .expectBody(ToolExecutionResult.class)
                .returnResult().getResponseBody();
        assertThat(result.success()).isFalse();
        assertThat(result.metadata().get("denied")).isEqualTo(Boolean.TRUE);
    }

    @Test
    @Order(10)
    void approvalDecisionResumesSuspendedToolExecution() {
        ToolExecutionResult suspended = client.post().uri("/v1/tools/shell.exec/invoke")
                .bodyValue(Map.of("arguments", Map.of("command", "echo approved > approved.txt")))
                .exchange()
                .expectStatus().isOk()
                .expectBody(ToolExecutionResult.class)
                .returnResult().getResponseBody();
        assertThat(suspended.success()).isFalse();
        assertThat(suspended.metadata().get("requiresApproval")).isEqualTo(Boolean.TRUE);
        String approvalId = String.valueOf(suspended.metadata().get("approvalId"));
        assertThat(approvalId).isNotBlank();

        ApprovalRequest pending = client.get().uri("/v1/approvals").exchange()
                .expectStatus().isOk()
                .expectBody(new ParameterizedTypeReference<PageResult<ApprovalRequest>>() {
                })
                .returnResult().getResponseBody().items().stream()
                .filter(item -> approvalId.equals(item.approvalId()))
                .findFirst()
                .orElseThrow(() -> new AssertionError("approval not pending: " + approvalId));
        assertThat(pending.isPending()).isTrue();

        ApprovalRequest decided = client.post().uri("/v1/approvals/" + approvalId + "/decision")
                .bodyValue(Map.of("decision", "ALLOW_ONCE", "decidedBy", "tester"))
                .exchange()
                .expectStatus().isOk()
                .expectBody(ApprovalRequest.class)
                .returnResult().getResponseBody();
        assertThat(decided.status()).isEqualTo("APPROVED");
        assertThat(decided.decision().name()).isEqualTo("ALLOW_ONCE");

        await(Duration.ofSeconds(15), () -> {
            PageResult<SandboxInstance> sandboxes = client.get().uri("/v1/sandboxes").exchange()
                    .expectStatus().isOk()
                    .expectBody(new ParameterizedTypeReference<PageResult<SandboxInstance>>() {
                    })
                    .returnResult().getResponseBody();
            return sandboxes.items().stream().findFirst().map(sandbox -> {
                CommandResult lookup = client.post()
                        .uri("/v1/sandboxes/" + sandbox.sandboxId() + "/commands")
                        .bodyValue(Map.of("command", "cat approved.txt"))
                        .exchange()
                        .expectStatus().isOk()
                        .expectBody(CommandResult.class)
                        .returnResult().getResponseBody();
                return lookup != null && lookup.exitCode() == 0
                        && lookup.stdout().contains("approved");
            }).orElse(false);
        });
    }

    @Test
    @Order(12)
    void memoryManagementApiRoundTrips() {
        client.post().uri("/v1/memories")
                .bodyValue(Map.of("botId", botId, "type", "FACT", "layer", "SEMANTIC",
                        "content", "User prefers concise weekly reports with charts",
                        "importance", 0.8))
                .exchange().expectStatus().is2xxSuccessful();

        PageResult<AgentMemory> all = client.get()
                .uri("/v1/memories/all?botId=" + botId + "&limit=50")
                .exchange().expectStatus().isOk()
                .expectBody(new ParameterizedTypeReference<PageResult<AgentMemory>>() {
                }).returnResult().getResponseBody();
        assertThat(all).isNotNull();
        AgentMemory memory = all.items().stream()
                .filter(item -> item.content().contains("concise weekly reports"))
                .findFirst().orElseThrow(() -> new AssertionError("memory not persisted: " + all.items()));

        AgentMemory pinned = client.post()
                .uri("/v1/memories/" + memory.memoryId() + "/pin?pinned=true")
                .exchange().expectStatus().isOk()
                .expectBody(AgentMemory.class).returnResult().getResponseBody();
        assertThat(pinned).isNotNull();
        assertThat(pinned.metadata().get("pinned")).isEqualTo(Boolean.TRUE);

        client.delete().uri("/v1/memories/" + memory.memoryId())
                .exchange().expectStatus().is2xxSuccessful();
        client.get().uri("/v1/memories/" + memory.memoryId())
                .exchange().expectStatus().isNotFound();
    }

    @Test
    @Order(30)
    void acceptsOptionalReasoningEffortAndRejectsUnknownValues() {
        BotProfile bot = client.post().uri("/v1/bots")
                .bodyValue(Map.of("name", "Effort Bot", "role", "delivery"))
                .exchange().expectStatus().isOk()
                .expectBody(BotProfile.class).returnResult().getResponseBody();
        assertThat(bot).isNotNull();

        AgentTask task = client.post().uri("/v1/bots/" + bot.botId() + "/tasks")
                .bodyValue(Map.of("goal", "Draft a one-line status update",
                        "reasoningEffort", "max"))
                .exchange().expectStatus().isOk()
                .expectBody(AgentTask.class).returnResult().getResponseBody();
        assertThat(task).isNotNull();
        assertThat(task.context()).containsEntry("reasoningEffort", "max");

        client.post().uri("/v1/bots/" + bot.botId() + "/tasks")
                .bodyValue(Map.of("goal", "x", "reasoningEffort", "extreme"))
                .exchange().expectStatus().isBadRequest();
    }

    private AgentTask awaitTask(String id, TaskStatus expected, Duration timeout) {
        Instant deadline = Instant.now().plus(timeout);
        while (Instant.now().isBefore(deadline)) {
            AgentTask task = client.get().uri("/v1/tasks/" + id).exchange()
                    .expectStatus().isOk()
                    .expectBody(AgentTask.class)
                    .returnResult().getResponseBody();
            if (task != null && task.status() == expected) {
                return task;
            }
            if (task != null && task.status().isTerminal() && task.status() != expected) {
                throw new AssertionError("Task " + id + " finished as " + task.status() + ": " + task.error());
            }
            sleep(150);
        }
        throw new AssertionError("Task " + id + " did not reach " + expected + " within " + timeout);
    }

    private void await(Duration timeout, Supplier<Boolean> condition) {
        Instant deadline = Instant.now().plus(timeout);
        while (Instant.now().isBefore(deadline)) {
            if (Boolean.TRUE.equals(condition.get())) {
                return;
            }
            sleep(200);
        }
        throw new AssertionError("Condition not met within " + timeout);
    }

    private static void sleep(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }
}