package com.example.grokbot.integration;

import static org.assertj.core.api.Assertions.assertThat;

import com.example.grokbot.artifact.domain.Artifact;
import com.example.grokbot.bot.domain.BotProfile;
import com.example.grokbot.chat.domain.ChatTurnResult;
import com.example.grokbot.chat.domain.Conversation;
import com.example.grokbot.common.util.PageResult;
import com.example.grokbot.deliverable.DeliverableFormatDescriptor;
import com.example.grokbot.deliverable.DeliverableResult;
import com.example.grokbot.artifact.ai.AiEditRun;
import com.example.grokbot.attachment.AttachmentView;
import com.example.grokbot.brain.BrainRunView;
import com.example.grokbot.deliverable.ensemble.EnsembleRun;
import com.example.grokbot.infrastructure.model.LlmSettingsView;
import com.example.grokbot.deliverable.routing.BotRouteResult;
import com.example.grokbot.interfaces.http.dto.BuiltinBotView;
import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.http.MediaType;
import org.springframework.http.client.MultipartBodyBuilder;
import org.springframework.web.reactive.function.BodyInserters;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.reactive.server.WebTestClient;
import reactor.core.publisher.Mono;

/**
 * Verifies the built-in deliverable bots (HTML / Markdown / draw.io / Excalidraw), direct deliverable
 * generation, the automatic artifact generated when a deliverable bot task completes, and the
 * static integration console.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"grokbot.agent.framework=deterministic", "grokbot.llm.provider=deterministic",
                "grokbot.task.poll-interval=100ms", "grokbot.routine.enabled=false"})
@ActiveProfiles("test")
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class DeliverableIntegrationTest {

    private WebTestClient client;

    @LocalServerPort
    private int port;

    private static List<BuiltinBotView> builtinBots;

    @BeforeEach
    void bindClient() {
        this.client = WebTestClient.bindToServer().baseUrl("http://localhost:" + port)
                .codecs(codecs -> codecs.defaultCodecs().maxInMemorySize(8 * 1024 * 1024))
                .build();
    }

    @Test
    @Order(1)
    void seedsNineBuiltinDeliverableBots() {
        PageResult<BuiltinBotView> bots = client.get().uri("/v1/builtin-bots").exchange()
                .expectStatus().isOk()
                .expectBody(new ParameterizedTypeReference<PageResult<BuiltinBotView>>() {
                })
                .returnResult().getResponseBody();
        assertThat(bots).isNotNull();
        assertThat(bots.items()).hasSize(11);
        builtinBots = bots.items();
        assertThat(builtinBots).extracting(BuiltinBotView::format)
                .contains("brain", "html", "markdown", "mindmap", "architecture", "drawio",
                        "excalidraw", "mermaid", "open-design", "svg", "pptx");
        assertThat(builtinBots).filteredOn(bot -> !"brain".equals(bot.format())).hasSize(10);
        assertThat(builtinBots).allSatisfy(bot -> {
            assertThat(bot.botId()).isNotBlank();
            assertThat(bot.name()).isNotBlank();
            assertThat(bot.samplePrompt()).isNotBlank();
            assertThat(bot.mimeType()).isNotBlank();
        });
    }

    @Test
    @Order(2)
    void exposesFormatDescriptorsWithBotIds() {
        PageResult<DeliverableFormatDescriptor> formats = client.get()
                .uri("/v1/deliverables/formats").exchange()
                .expectStatus().isOk()
                .expectBody(new ParameterizedTypeReference<PageResult<DeliverableFormatDescriptor>>() {
                })
                .returnResult().getResponseBody();
        assertThat(formats).isNotNull();
        assertThat(formats.items()).hasSize(10);
        assertThat(formats.items()).allSatisfy(format -> {
            assertThat(format.format()).isNotBlank();
            assertThat(format.botId()).isNotBlank();
            assertThat(format.extension()).isNotBlank();
        });
    }

    @Test
    @Order(20)
    void generatesBinaryPptxDeckThroughTheDeliverableApi() throws Exception {
        String deck = """
                # AI 客服产品路演
                > 面向管理层 / 简洁专业
                ---
                ## 市场痛点
                - 客服响应慢
                - 知识分散
                > 先讲清楚为什么现在必须做。
                ---
                ## 产品方案
                - 统一知识库
                - 多轮对话
                ---
                ## 路线图
                - Q1 内测
                - Q2 商业化
                ---
                ## 结论 / 下一步
                - 批准试点
                - 明确负责人
                """;
        DeliverableResult result = client.post().uri("/v1/deliverables")
                .bodyValue(Map.of("format", "pptx", "title", "AI 客服产品路演",
                        "content", deck,
                        "metadata", Map.of("pptTemplate", "tech", "pptTheme", "ocean",
                                "pptIcons", true, "pptIllustrations", true)))
                .exchange().expectStatus().isOk()
                .expectBody(DeliverableResult.class).returnResult().getResponseBody();
        assertThat(result).isNotNull();
        assertThat(result.format()).isEqualTo("pptx");
        assertThat(result.fileName()).endsWith(".pptx");
        assertThat(result.mimeType()).contains("presentationml");
        assertThat(result.sizeBytes()).isGreaterThan(1000);

        byte[] bytes = client.get().uri("/v1/artifacts/" + result.artifactId() + "/content")
                .exchange().expectStatus().isOk()
                .expectBody(byte[].class).returnResult().getResponseBody();
        assertThat(bytes).isNotNull();
        assertThat(bytes[0]).isEqualTo((byte) 0x50);
        assertThat(bytes[1]).isEqualTo((byte) 0x4b);

        int slides = 0;
        try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(bytes))) {
            ZipEntry entry;
            while ((entry = zip.getNextEntry()) != null) {
                if (entry.getName().matches("ppt/slides/slide\\d+\\.xml")) {
                    slides++;
                }
            }
        }
        assertThat(slides).isGreaterThanOrEqualTo(5);

        Artifact artifact = client.get().uri("/v1/artifacts/" + result.artifactId())
                .exchange().expectStatus().isOk()
                .expectBody(Artifact.class).returnResult().getResponseBody();
        assertThat(artifact).isNotNull();
        assertThat(((Number) artifact.metadata().get("slideCount")).intValue())
                .isGreaterThanOrEqualTo(5);
        assertThat((List<?>) artifact.metadata().get("slides")).isNotEmpty();
        assertThat(artifact.metadata()).containsEntry("pptTemplate", "tech")
                .containsEntry("pptTheme", "ocean");
        assertThat(((Number) artifact.metadata().get("pptIconCount")).intValue())
                .isGreaterThan(0);
        assertThat(((Number) artifact.metadata().get("pptImageCount")).intValue())
                .isGreaterThanOrEqualTo(1);
    }

    @Test
    @Order(3)
    void generatesEveryFormatDirectly() {
        Map<String, String> expectedMarkers = Map.of(
                "html", "<!DOCTYPE html>",
                "markdown", "# ",
                "drawio", "<mxfile",
                "excalidraw", "\"type\" : \"excalidraw\"");
        for (String format : List.of("html", "markdown", "drawio", "excalidraw")) {
            DeliverableResult result = client.post().uri("/v1/deliverables")
                    .bodyValue(Map.of(
                            "format", format,
                            "title", "联调测试 " + format,
                            "prompt", "生成一份关于多 Agent 平台的 " + format + " 交付物",
                            "content", "# 多 Agent 平台\n\n## 目标\n- 统一任务运行时\n- 双 Agent 框架适配\n"))
                    .exchange()
                    .expectStatus().isOk()
                    .expectBody(DeliverableResult.class)
                    .returnResult().getResponseBody();
            assertThat(result).isNotNull();
            assertThat(result.artifactId()).startsWith("art_");
            assertThat(result.format()).isEqualTo(format);
            assertThat(result.downloadUrl()).startsWith("/v1/artifacts/");

            byte[] bytes = client.get().uri("/v1/artifacts/" + result.artifactId() + "/content")
                    .exchange().expectStatus().isOk()
                    .expectBody(byte[].class).returnResult().getResponseBody();
            String downloaded = new String(bytes, StandardCharsets.UTF_8);
            assertThat(downloaded).contains(expectedMarkers.get(format));
        }
    }

    @Test
    @Order(4)
    void completedDeliverableBotTaskProducesArtifactAutomatically() {
        BuiltinBotView htmlBot = builtinBots.stream()
                .filter(bot -> "html".equals(bot.format()))
                .findFirst().orElseThrow();
        Conversation conversation = client.post().uri("/v1/bots/" + htmlBot.botId() + "/chats")
                .bodyValue(Map.of("title", "交付物联调会话"))
                .exchange().expectStatus().isOk()
                .expectBody(Conversation.class).returnResult().getResponseBody();
        ChatTurnResult turn = client.post()
                .uri("/v1/chats/" + conversation.conversationId() + "/messages")
                .bodyValue(Map.of("content", "生成一份产品发布说明的 HTML 页面，包含亮点与升级步骤"))
                .exchange().expectStatus().isOk()
                .expectBody(ChatTurnResult.class).returnResult().getResponseBody();
        assertThat(turn.taskIds()).hasSize(1);
        String taskId = turn.taskIds().get(0);
        awaitTask(taskId, Duration.ofSeconds(30));

        List<Artifact> artifacts = awaitArtifacts(taskId, Duration.ofSeconds(20));
        assertThat(artifacts).isNotEmpty();
        assertThat(artifacts.get(0).metadata()).containsEntry("deliverableFormat", "html");
        assertThat(artifacts.get(0).name()).endsWith(".html");
        String content = new String(client.get()
                .uri("/v1/artifacts/" + artifacts.get(0).artifactId() + "/content")
                .exchange().expectStatus().isOk()
                .expectBody(byte[].class).returnResult().getResponseBody(), StandardCharsets.UTF_8);
        assertThat(content).startsWith("<!DOCTYPE html>").contains("产品发布说明");
    }

    @Test
    @Order(11)
    void llmSettingsUseFileDefaultsAndAllowWebOverride() {
        LlmSettingsView initial = client.get().uri("/v1/settings/llm").exchange()
                .expectStatus().isOk()
                .expectBody(LlmSettingsView.class)
                .returnResult().getResponseBody();
        assertThat(initial).isNotNull();
        assertThat(initial.source()).isEqualTo("file");
        assertThat(initial.providers()).contains("deepseek", "deterministic");
        assertThat(initial.apiKeyMasked()).doesNotContain("sk-");

        LlmSettingsView updated = client.put().uri("/v1/settings/llm")
                .bodyValue(Map.of(
                        "provider", "deterministic",
                        "model", "test-model",
                        "temperature", 0.1,
                        "maxTokens", 512))
                .exchange()
                .expectStatus().isOk()
                .expectBody(LlmSettingsView.class)
                .returnResult().getResponseBody();
        assertThat(updated).isNotNull();
        assertThat(updated.source()).isEqualTo("web");
        assertThat(updated.provider()).isEqualTo("deterministic");
        assertThat(updated.model()).isEqualTo("test-model");
        assertThat(updated.activeGateway()).isEqualTo("deterministic");

        LlmSettingsView reset = client.post().uri("/v1/settings/llm/reset").exchange()
                .expectStatus().isOk()
                .expectBody(LlmSettingsView.class)
                .returnResult().getResponseBody();
        assertThat(reset).isNotNull();
        assertThat(reset.source()).isEqualTo("file");
    }

    @Test
    @Order(12)
    void brainBotPlansDelegatesAndAggregatesByDefault() {
        BrainRunView started = client.post().uri("/v1/brain/runs")
                .bodyValue(Map.of("prompt",
                        "为多 Agent 平台生成发布说明，覆盖核心亮点、架构要点和升级步骤"))
                .exchange()
                .expectStatus().isOk()
                .expectBody(BrainRunView.class)
                .returnResult().getResponseBody();
        assertThat(started).isNotNull();
        assertThat(started.status()).isEqualTo("RUNNING");
        assertThat(started.plan()).isNotNull();
        assertThat(started.plan().formats()).isNotEmpty();
        assertThat(started.plan().steps()).hasSize(started.plan().formats().size());
        assertThat(started.ensembleId()).startsWith("ens_");

        BrainRunView done = awaitBrain(started.brainRunId(), Duration.ofSeconds(90));
        assertThat(done.status()).isEqualTo("SUCCEEDED");
        assertThat(done.participants()).isNotEmpty();
        assertThat(done.participants()).allSatisfy(participant ->
                assertThat(participant.status()).isEqualTo("SUCCEEDED"));
        assertThat(done.finalArtifactId()).startsWith("art_");
        assertThat(done.finalFileName()).endsWith(".html");
        byte[] content = client.get()
                .uri("/v1/artifacts/" + done.finalArtifactId() + "/content")
                .exchange().expectStatus().isOk()
                .expectBody(byte[].class).returnResult().getResponseBody();
        assertThat(new String(content, StandardCharsets.UTF_8)).startsWith("<!DOCTYPE html>");
    }

    @Test
    @Order(13)
    void brainRunRequiresPrompt() {
        client.post().uri("/v1/brain/runs")
                .bodyValue(Map.of("title", "missing prompt"))
                .exchange()
                .expectStatus().isBadRequest();
    }

    @Test
    @Order(8)
    void runsMultipleBotsInParallelAndAggregatesOneDeliverable() {
        BuiltinBotView htmlBot = builtinBots.stream()
                .filter(bot -> "html".equals(bot.format())).findFirst().orElseThrow();
        BuiltinBotView markdownBot = builtinBots.stream()
                .filter(bot -> "markdown".equals(bot.format())).findFirst().orElseThrow();
        EnsembleRun created = client.post().uri("/v1/ensembles")
                .bodyValue(Map.of(
                        "prompt", "生成多 Agent 平台发布说明，包含亮点与升级步骤",
                        "title", "并行多 Bot 汇总",
                        "botIds", List.of(htmlBot.botId(), markdownBot.botId()),
                        "mode", "parallel",
                        "aggregationFormat", "markdown"))
                .exchange()
                .expectStatus().isOk()
                .expectBody(EnsembleRun.class)
                .returnResult().getResponseBody();
        assertThat(created).isNotNull();
        assertThat(created.status()).isEqualTo("RUNNING");
        assertThat(created.participants()).hasSize(2);

        EnsembleRun done = awaitEnsemble(created.ensembleId(), Duration.ofSeconds(60));
        assertThat(done.status()).isEqualTo("SUCCEEDED");
        assertThat(done.participants()).hasSize(2);
        assertThat(done.participants()).allSatisfy(participant -> {
            assertThat(participant.status()).isEqualTo("SUCCEEDED");
            assertThat(participant.taskId()).isNotBlank();
        });
        assertThat(done.finalArtifactId()).startsWith("art_");
        assertThat(done.finalFileName()).endsWith(".md");
        assertThat(done.summary()).contains("执行概览").contains("HTML 交付物 Bot")
                .contains("Markdown 交付物 Bot");
        byte[] content = client.get()
                .uri("/v1/artifacts/" + done.finalArtifactId() + "/content")
                .exchange().expectStatus().isOk()
                .expectBody(byte[].class).returnResult().getResponseBody();
        assertThat(new String(content, StandardCharsets.UTF_8)).contains("执行概览");
    }

    @Test
    @Order(9)
    void runsMultipleBotsSeriallyAndPreservesOrder() {
        EnsembleRun created = client.post().uri("/v1/ensembles")
                .bodyValue(Map.of(
                        "prompt", "生成产品发布说明，覆盖架构与升级步骤",
                        "title", "串行多 Bot 汇总",
                        "formats", List.of("html", "markdown"),
                        "mode", "serial",
                        "aggregationFormat", "html"))
                .exchange()
                .expectStatus().isOk()
                .expectBody(EnsembleRun.class)
                .returnResult().getResponseBody();
        assertThat(created).isNotNull();
        assertThat(created.participants()).extracting(participant -> participant.format())
                .containsExactly("html", "markdown");

        EnsembleRun done = awaitEnsemble(created.ensembleId(), Duration.ofSeconds(60));
        assertThat(done.status()).isEqualTo("SUCCEEDED");
        assertThat(done.participants()).extracting(participant -> participant.format())
                .containsExactly("html", "markdown");
        assertThat(done.finalFileName()).endsWith(".html");
        byte[] content = client.get()
                .uri("/v1/artifacts/" + done.finalArtifactId() + "/content")
                .exchange().expectStatus().isOk()
                .expectBody(byte[].class).returnResult().getResponseBody();
        assertThat(new String(content, StandardCharsets.UTF_8)).startsWith("<!DOCTYPE html>");
    }

    @Test
    @Order(10)
    void rejectsEnsembleWithoutPrompt() {
        client.post().uri("/v1/ensembles")
                .bodyValue(Map.of("mode", "parallel"))
                .exchange()
                .expectStatus().isBadRequest();
    }

    @Test
    @Order(6)
    void routesPromptsToTheMostSuitableBuiltinBot() {
        Map<String, String> cases = new LinkedHashMap<>();
        cases.put("生成一份产品发布说明的 HTML 页面，包含亮点与升级步骤", "html");
        cases.put("整理一份季度复盘 Markdown 文档报告", "markdown");
        cases.put("画一张微服务系统架构图，包含网关与数据库", "architecture");
        cases.put("画一个手绘风格的白板草图，梳理头脑风暴", "excalidraw");
        cases.forEach((prompt, expectedFormat) -> {
            BotRouteResult route = client.post().uri("/v1/bots/route")
                    .bodyValue(Map.of("prompt", prompt))
                    .exchange()
                    .expectStatus().isOk()
                    .expectBody(BotRouteResult.class)
                    .returnResult().getResponseBody();
            assertThat(route).isNotNull();
            assertThat(route.format()).as(prompt).isEqualTo(expectedFormat);
            assertThat(route.botId()).isNotBlank();
            assertThat(route.confidence()).isGreaterThan(0.3);
        });
    }

    @Test
    @Order(7)
    void directDeliverableWithoutBotOrFormatUsesRouter() {
        DeliverableResult routed = client.post().uri("/v1/deliverables")
                .bodyValue(Map.of(
                        "prompt", "画一个 Agent 平台架构图，包含客户端、任务运行时与 Agent 运行时",
                        "title", "自动路由架构图"))
                .exchange()
                .expectStatus().isOk()
                .expectBody(DeliverableResult.class)
                .returnResult().getResponseBody();
        assertThat(routed).isNotNull();
        assertThat(routed.format()).isEqualTo("architecture");
        byte[] bytes = client.get().uri("/v1/artifacts/" + routed.artifactId() + "/content")
                .exchange().expectStatus().isOk()
                .expectBody(byte[].class).returnResult().getResponseBody();
        assertThat(new String(bytes, StandardCharsets.UTF_8))
                .contains("\"type\" : \"architecture\"").contains("nodes");
    }

    @Test
    @Order(14)
    void editsTextArtifactAsNewVersion() {
        DeliverableResult result = client.post().uri("/v1/deliverables")
                .bodyValue(Map.of(
                        "format", "markdown",
                        "prompt", "生成一份可编辑的 Markdown 发布说明",
                        "title", "可编辑交付物"))
                .exchange()
                .expectStatus().isOk()
                .expectBody(DeliverableResult.class)
                .returnResult().getResponseBody();
        assertThat(result).isNotNull();

        Artifact before = client.get().uri("/v1/artifacts/" + result.artifactId())
                .exchange().expectStatus().isOk()
                .expectBody(Artifact.class).returnResult().getResponseBody();
        assertThat(before).isNotNull();

        String edited = "# 已编辑的发布说明\n\n这是通过控制台编辑并保存的新版本。\n";
        Artifact after = client.put().uri("/v1/artifacts/" + result.artifactId())
                .bodyValue(Map.of("content", edited, "note", "integration edit"))
                .exchange().expectStatus().isOk()
                .expectBody(Artifact.class).returnResult().getResponseBody();
        assertThat(after).isNotNull();
        assertThat(after.artifactId()).isEqualTo(result.artifactId());
        assertThat(after.version()).isGreaterThan(before.version());
        assertThat(after.metadata()).containsEntry("note", "integration edit");

        byte[] bytes = client.get().uri("/v1/artifacts/" + result.artifactId() + "/content")
                .exchange().expectStatus().isOk()
                .expectBody(byte[].class).returnResult().getResponseBody();
        assertThat(new String(bytes, StandardCharsets.UTF_8)).isEqualTo(edited);
    }

    @Test
    @Order(21)
    void conversationArtifactsCanBePackagedAsZip() throws Exception {
        BuiltinBotView markdownBot = ensureBuiltinBots().stream()
                .filter(bot -> "markdown".equals(bot.format())).findFirst().orElseThrow();
        Conversation conversation = client.post()
                .uri("/v1/bots/" + markdownBot.botId() + "/chats")
                .bodyValue(Map.of("title", "产物打包测试"))
                .exchange().expectStatus().isOk()
                .expectBody(Conversation.class).returnResult().getResponseBody();
        assertThat(conversation).isNotNull();
        ChatTurnResult turn = client.post()
                .uri("/v1/chats/" + conversation.conversationId() + "/messages")
                .bodyValue(Map.of("content", "生成一份会话打包测试 Markdown 文档"))
                .exchange().expectStatus().isOk()
                .expectBody(ChatTurnResult.class).returnResult().getResponseBody();
        assertThat(turn).isNotNull();
        awaitTask(turn.taskIds().get(0), Duration.ofSeconds(30));
        List<Artifact> artifacts = awaitArtifacts(turn.taskIds().get(0), Duration.ofSeconds(20));
        assertThat(artifacts).isNotEmpty();

        PageResult<Artifact> conversationArtifacts = client.get()
                .uri("/v1/chats/" + conversation.conversationId() + "/artifacts")
                .exchange().expectStatus().isOk()
                .expectBody(new ParameterizedTypeReference<PageResult<Artifact>>() {
                }).returnResult().getResponseBody();
        assertThat(conversationArtifacts).isNotNull();
        assertThat(conversationArtifacts.items()).isNotEmpty();

        byte[] archive = client.get()
                .uri("/v1/chats/" + conversation.conversationId() + "/artifacts/archive")
                .exchange().expectStatus().isOk()
                .expectHeader().contentTypeCompatibleWith("application/zip")
                .expectBody(byte[].class).returnResult().getResponseBody();
        assertThat(archive).isNotEmpty();
        List<String> entries = new java.util.ArrayList<>();
        try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(archive))) {
            ZipEntry entry;
            while ((entry = zip.getNextEntry()) != null) {
                entries.add(entry.getName());
            }
        }
        assertThat(entries).contains("manifest.json");
        assertThat(entries).anySatisfy(name -> assertThat(name).endsWith(".md"));
    }

    @Test
    @Order(22)
    void scheduledRoutinesCanBeManagedAndTriggered() {
        BuiltinBotView markdownBot = ensureBuiltinBots().stream()
                .filter(bot -> "markdown".equals(bot.format())).findFirst().orElseThrow();
        var routine = client.post().uri("/v1/routines")
                .bodyValue(Map.of(
                        "name", "集成测试定时任务",
                        "botId", markdownBot.botId(),
                        "triggerType", "CRON",
                        "triggerExpression", "0 9 * * *",
                        "timezone", "Asia/Shanghai",
                        "input", Map.of("prompt", "生成每日发布简报"),
                        "enabled", true))
                .exchange().expectStatus().isOk()
                .expectBody(com.example.grokbot.routine.domain.RoutineDefinition.class)
                .returnResult().getResponseBody();
        assertThat(routine).isNotNull();
        assertThat(routine.routineId()).startsWith("rt_");

        var paused = client.post().uri("/v1/routines/" + routine.routineId() + "/pause")
                .exchange().expectStatus().isOk()
                .expectBody(com.example.grokbot.routine.domain.RoutineDefinition.class)
                .returnResult().getResponseBody();
        assertThat(paused).isNotNull();
        assertThat(paused.enabled()).isFalse();
        var resumed = client.post().uri("/v1/routines/" + routine.routineId() + "/resume")
                .exchange().expectStatus().isOk()
                .expectBody(com.example.grokbot.routine.domain.RoutineDefinition.class)
                .returnResult().getResponseBody();
        assertThat(resumed).isNotNull();
        assertThat(resumed.enabled()).isTrue();

        var run = client.post().uri("/v1/routines/" + routine.routineId() + "/trigger")
                .exchange().expectStatus().isOk()
                .expectBody(com.example.grokbot.routine.domain.RoutineRun.class)
                .returnResult().getResponseBody();
        assertThat(run).isNotNull();
        assertThat(run.taskId()).startsWith("task_");
        var task = client.get().uri("/v1/tasks/" + run.taskId())
                .exchange().expectStatus().isOk()
                .expectBody(com.example.grokbot.agent.domain.AgentTask.class)
                .returnResult().getResponseBody();
        assertThat(task).isNotNull();
        assertThat(task.goal()).isEqualTo("生成每日发布简报");
        client.post().uri("/v1/tasks/" + run.taskId() + "/cancel").exchange();

        client.delete().uri("/v1/routines/" + routine.routineId())
                .exchange().expectStatus().isOk();
    }

    private List<BuiltinBotView> ensureBuiltinBots() {
        if (builtinBots == null) {
            PageResult<BuiltinBotView> page = client.get().uri("/v1/builtin-bots")
                    .exchange().expectStatus().isOk()
                    .expectBody(new ParameterizedTypeReference<PageResult<BuiltinBotView>>() {
                    }).returnResult().getResponseBody();
            builtinBots = page == null ? List.of() : page.items();
        }
        return builtinBots;
    }

    @Test
    @Order(20)
    void artifactConversionsConvertBetweenFormatsLocally() {
        DeliverableResult markdown = client.post().uri("/v1/deliverables")
                .bodyValue(Map.of("format", "markdown",
                        "content", "# 旅行计划\n\n## 准备\n- 护照\n- 签证\n\n## 行程\n- 浅草寺\n",
                        "title", "旅行脑图"))
                .exchange().expectStatus().isOk()
                .expectBody(DeliverableResult.class).returnResult().getResponseBody();
        assertThat(markdown).isNotNull();

        var targets = client.get().uri("/v1/artifacts/" + markdown.artifactId() + "/conversions")
                .exchange().expectStatus().isOk()
                .expectBody(new ParameterizedTypeReference<
                        com.example.grokbot.deliverable.conversion.ArtifactConversionService.ConversionTargets>() {
                }).returnResult().getResponseBody();
        assertThat(targets).isNotNull();
        assertThat(targets.targets()).extracting(
                com.example.grokbot.deliverable.conversion.ArtifactConversionService.ConversionTargets.Target::format)
                .contains("drawio", "excalidraw");

        DeliverableResult mindmap = client.post()
                .uri("/v1/artifacts/" + markdown.artifactId() + "/conversions")
                .bodyValue(Map.of("targetFormat", "drawio", "title", "旅行脑图"))
                .exchange().expectStatus().isOk()
                .expectBody(DeliverableResult.class).returnResult().getResponseBody();
        assertThat(mindmap).isNotNull();
        assertThat(mindmap.format()).isEqualTo("drawio");
        byte[] mindmapBytes = client.get()
                .uri("/v1/artifacts/" + mindmap.artifactId() + "/content")
                .exchange().expectStatus().isOk()
                .expectBody(byte[].class).returnResult().getResponseBody();
        assertThat(new String(mindmapBytes, StandardCharsets.UTF_8))
                .contains("<mxfile").contains("旅行计划").contains("浅草寺");

        DeliverableResult mermaid = client.post().uri("/v1/deliverables")
                .bodyValue(Map.of("format", "mermaid",
                        "content", "flowchart TD\n  A[开始] --> B[结束]\n",
                        "title", "审批流程"))
                .exchange().expectStatus().isOk()
                .expectBody(DeliverableResult.class).returnResult().getResponseBody();
        assertThat(mermaid).isNotNull();
        DeliverableResult convertedMermaid = client.post()
                .uri("/v1/artifacts/" + mermaid.artifactId() + "/conversions")
                .bodyValue(Map.of("targetFormat", "excalidraw"))
                .exchange().expectStatus().isOk()
                .expectBody(DeliverableResult.class).returnResult().getResponseBody();
        assertThat(convertedMermaid).isNotNull();
        assertThat(convertedMermaid.format()).isEqualTo("excalidraw");

        DeliverableResult html = client.post().uri("/v1/deliverables")
                .bodyValue(Map.of("format", "html",
                        "content", "<!DOCTYPE html><html><head><title>产品首页</title></head><body>"
                                + "<h1>AutoBot</h1><h2>核心能力</h2><ul><li>多 Agent 协作</li></ul></body></html>",
                        "title", "产品首页"))
                .exchange().expectStatus().isOk()
                .expectBody(DeliverableResult.class).returnResult().getResponseBody();
        assertThat(html).isNotNull();
        DeliverableResult design = client.post()
                .uri("/v1/artifacts/" + html.artifactId() + "/conversions")
                .bodyValue(Map.of("targetFormat", "open-design"))
                .exchange().expectStatus().isOk()
                .expectBody(DeliverableResult.class).returnResult().getResponseBody();
        assertThat(design).isNotNull();
        assertThat(design.format()).isEqualTo("open-design");
    }

    @Test
    @Order(21)
    void convertsMarkdownToMindMapAndBackThroughTheApi() {
        String markdown = """
                # 产品规划
                ## 用户
                - 运营
                - 客服
                ## 方案
                - 统一知识库
                """;
        DeliverableResult source = client.post().uri("/v1/deliverables")
                .bodyValue(Map.of("format", "markdown", "content", markdown, "title", "产品规划"))
                .exchange().expectStatus().isOk()
                .expectBody(DeliverableResult.class).returnResult().getResponseBody();
        assertThat(source).isNotNull();

        var targets = client.get().uri("/v1/artifacts/" + source.artifactId() + "/conversions")
                .exchange().expectStatus().isOk()
                .expectBody(new ParameterizedTypeReference<
                        com.example.grokbot.deliverable.conversion.ArtifactConversionService.ConversionTargets>() {
                }).returnResult().getResponseBody();
        assertThat(targets).isNotNull();
        assertThat(targets.targets()).extracting(
                com.example.grokbot.deliverable.conversion.ArtifactConversionService.ConversionTargets.Target::format)
                .contains("mindmap", "pptx", "drawio", "excalidraw");

        DeliverableResult mindmap = client.post()
                .uri("/v1/artifacts/" + source.artifactId() + "/conversions")
                .bodyValue(Map.of("targetFormat", "mindmap", "title", "产品规划脑图"))
                .exchange().expectStatus().isOk()
                .expectBody(DeliverableResult.class).returnResult().getResponseBody();
        assertThat(mindmap).isNotNull();
        assertThat(mindmap.format()).isEqualTo("mindmap");
        assertThat(mindmap.fileName()).endsWith(".mindmap.json");

        String mindmapJson = new String(client.get()
                .uri("/v1/artifacts/" + mindmap.artifactId() + "/content")
                .exchange().expectStatus().isOk()
                .expectBody(byte[].class).returnResult().getResponseBody(), StandardCharsets.UTF_8);
        assertThat(mindmapJson).contains("\"type\" : \"mindmap\"")
                .contains("产品规划")
                .contains("统一知识库");

        DeliverableResult restored = client.post()
                .uri("/v1/artifacts/" + mindmap.artifactId() + "/conversions")
                .bodyValue(Map.of("targetFormat", "markdown"))
                .exchange().expectStatus().isOk()
                .expectBody(DeliverableResult.class).returnResult().getResponseBody();
        assertThat(restored).isNotNull();
        assertThat(restored.format()).isEqualTo("markdown");
        String restoredMarkdown = new String(client.get()
                .uri("/v1/artifacts/" + restored.artifactId() + "/content")
                .exchange().expectStatus().isOk()
                .expectBody(byte[].class).returnResult().getResponseBody(), StandardCharsets.UTF_8);
        assertThat(restoredMarkdown).contains("# 产品规划")
                .contains("## 用户")
                .contains("统一知识库");
    }

    @Test
    @Order(22)
    void convertsMarkdownToPptxAndBackThroughTheApi() {
        String markdown = """
                # AI 客服产品路演
                > 面向管理层 / 简洁专业
                ---
                ## 市场痛点
                - 客服响应慢
                - 知识分散
                > 先讲清楚为什么现在必须做。
                ---
                ## 产品方案
                - 统一知识库
                - 多轮对话
                ---
                ## 结论 / 下一步
                - 批准试点
                - 明确负责人
                """;
        DeliverableResult source = client.post().uri("/v1/deliverables")
                .bodyValue(Map.of("format", "markdown", "content", markdown,
                        "title", "AI 客服产品路演"))
                .exchange().expectStatus().isOk()
                .expectBody(DeliverableResult.class).returnResult().getResponseBody();
        assertThat(source).isNotNull();

        DeliverableResult deck = client.post()
                .uri("/v1/artifacts/" + source.artifactId() + "/conversions")
                .bodyValue(Map.of("targetFormat", "pptx", "title", "AI 客服产品路演"))
                .exchange().expectStatus().isOk()
                .expectBody(DeliverableResult.class).returnResult().getResponseBody();
        assertThat(deck).isNotNull();
        assertThat(deck.format()).isEqualTo("pptx");
        assertThat(deck.fileName()).endsWith(".pptx");
        assertThat(deck.sizeBytes()).isGreaterThan(1000);

        byte[] pptx = client.get().uri("/v1/artifacts/" + deck.artifactId() + "/content")
                .exchange().expectStatus().isOk()
                .expectBody(byte[].class).returnResult().getResponseBody();
        assertThat(pptx).isNotNull();
        assertThat(pptx[0]).isEqualTo((byte) 0x50);
        assertThat(pptx[1]).isEqualTo((byte) 0x4b);

        var targets = client.get().uri("/v1/artifacts/" + deck.artifactId() + "/conversions")
                .exchange().expectStatus().isOk()
                .expectBody(new ParameterizedTypeReference<
                        com.example.grokbot.deliverable.conversion.ArtifactConversionService.ConversionTargets>() {
                }).returnResult().getResponseBody();
        assertThat(targets).isNotNull();
        assertThat(targets.sourceFormat()).isEqualTo("pptx");
        assertThat(targets.targets()).extracting(
                com.example.grokbot.deliverable.conversion.ArtifactConversionService.ConversionTargets.Target::format)
                .containsExactly("markdown");

        DeliverableResult restored = client.post()
                .uri("/v1/artifacts/" + deck.artifactId() + "/conversions")
                .bodyValue(Map.of("targetFormat", "markdown"))
                .exchange().expectStatus().isOk()
                .expectBody(DeliverableResult.class).returnResult().getResponseBody();
        assertThat(restored).isNotNull();
        assertThat(restored.format()).isEqualTo("markdown");
        String restoredMarkdown = new String(client.get()
                .uri("/v1/artifacts/" + restored.artifactId() + "/content")
                .exchange().expectStatus().isOk()
                .expectBody(byte[].class).returnResult().getResponseBody(), StandardCharsets.UTF_8);
        assertThat(restoredMarkdown).contains("# AI 客服产品路演")
                .contains("## 市场痛点")
                .contains("客服响应慢")
                .contains("## 产品方案")
                .contains("统一知识库");
    }

    @Test
    @Order(23)
    void chatMetadataSelectsPptDesignForTheAutoGeneratedDeck() {
        BuiltinBotView pptxBot = ensureBuiltinBots().stream()
                .filter(bot -> "pptx".equals(bot.format())).findFirst().orElseThrow();
        Conversation conversation = client.post().uri("/v1/bots/" + pptxBot.botId() + "/chats")
                .bodyValue(Map.of("title", "PPT 设计选项", "type", "DIRECT"))
                .exchange().expectStatus().isOk()
                .expectBody(Conversation.class).returnResult().getResponseBody();
        assertThat(conversation).isNotNull();

        ChatTurnResult turn = client.post()
                .uri("/v1/chats/" + conversation.conversationId() + "/messages")
                .bodyValue(Map.of(
                        "content", "生成一份面向董事会的产品发布 PPT",
                        "metadata", Map.of("pptTemplate", "executive", "pptTheme", "corporate",
                                "pptIcons", false, "pptIllustrations", false)))
                .exchange().expectStatus().isOk()
                .expectBody(ChatTurnResult.class).returnResult().getResponseBody();
        assertThat(turn).isNotNull();
        assertThat(turn.taskIds()).isNotEmpty();
        awaitTask(turn.taskIds().get(0), Duration.ofSeconds(30));

        List<Artifact> artifacts = awaitArtifacts(turn.taskIds().get(0), Duration.ofSeconds(20));
        Artifact deck = artifacts.stream()
                .filter(artifact -> artifact.name() != null && artifact.name().endsWith(".pptx"))
                .findFirst().orElseThrow();
        assertThat(deck.metadata()).containsEntry("pptTemplate", "executive")
                .containsEntry("pptTheme", "corporate")
                .containsEntry("pptIconCount", 0);
    }

    @Test
    @Order(24)
    void generatesAndConvertsArchitectureDiagram() {
        String architecture = """
                {"type":"architecture","version":"1.0","title":"客服系统架构",
                 "description":"验收用架构图",
                 "style":{"theme":"teal","layout":"layered","direction":"LR","showLegend":true},
                 "groups":[{"id":"g1","title":"接入层"},{"id":"g2","title":"服务层"},
                           {"id":"g3","title":"数据层"}],
                 "nodes":[
                   {"id":"api","title":"API 网关","group":"g1","kind":"gateway","tech":"Kong"},
                   {"id":"chat","title":"会话服务","group":"g2","kind":"service",
                    "tech":"Spring Boot"},
                   {"id":"db","title":"PostgreSQL","group":"g3","kind":"database","tech":"主从"}
                 ],
                 "edges":[
                   {"id":"e1","from":"api","to":"chat","label":"REST","kind":"sync"},
                   {"id":"e2","from":"chat","to":"db","label":"SQL","kind":"data"}
                 ]}
                """;
        DeliverableResult result = client.post().uri("/v1/deliverables")
                .bodyValue(Map.of("format", "architecture", "title", "客服系统架构",
                        "content", architecture))
                .exchange().expectStatus().isOk()
                .expectBody(DeliverableResult.class).returnResult().getResponseBody();
        assertThat(result).isNotNull();
        assertThat(result.format()).isEqualTo("architecture");
        assertThat(result.fileName()).endsWith(".architecture.json");
        String json = new String(client.get()
                .uri("/v1/artifacts/" + result.artifactId() + "/content")
                .exchange().expectStatus().isOk()
                .expectBody(byte[].class).returnResult().getResponseBody(), StandardCharsets.UTF_8);
        assertThat(json).contains("\"type\" : \"architecture\"").contains("会话服务");

        var targets = client.get().uri("/v1/artifacts/" + result.artifactId() + "/conversions")
                .exchange().expectStatus().isOk()
                .expectBody(new ParameterizedTypeReference<
                        com.example.grokbot.deliverable.conversion.ArtifactConversionService.ConversionTargets>() {
                }).returnResult().getResponseBody();
        assertThat(targets).isNotNull();
        assertThat(targets.targets()).extracting(
                com.example.grokbot.deliverable.conversion.ArtifactConversionService.ConversionTargets.Target::format)
                .containsExactly("drawio", "svg");

        DeliverableResult drawio = client.post()
                .uri("/v1/artifacts/" + result.artifactId() + "/conversions")
                .bodyValue(Map.of("targetFormat", "drawio"))
                .exchange().expectStatus().isOk()
                .expectBody(DeliverableResult.class).returnResult().getResponseBody();
        assertThat(drawio).isNotNull();
        assertThat(drawio.format()).isEqualTo("drawio");
        String drawioXml = new String(client.get()
                .uri("/v1/artifacts/" + drawio.artifactId() + "/content")
                .exchange().expectStatus().isOk()
                .expectBody(byte[].class).returnResult().getResponseBody(), StandardCharsets.UTF_8);
        assertThat(drawioXml).contains("<mxfile").contains("会话服务");

        DeliverableResult svg = client.post()
                .uri("/v1/artifacts/" + result.artifactId() + "/conversions")
                .bodyValue(Map.of("targetFormat", "svg"))
                .exchange().expectStatus().isOk()
                .expectBody(DeliverableResult.class).returnResult().getResponseBody();
        assertThat(svg).isNotNull();
        assertThat(svg.format()).isEqualTo("svg");
        String svgContent = new String(client.get()
                .uri("/v1/artifacts/" + svg.artifactId() + "/content")
                .exchange().expectStatus().isOk()
                .expectBody(byte[].class).returnResult().getResponseBody(), StandardCharsets.UTF_8);
        assertThat(svgContent).startsWith("<svg").contains("客服系统架构");
    }

    @Test
    @Order(19)
    void posAttachmentsConvertToMatchingDeliverableFormats() {
        String sequencePos = """
                {"diagram":{"elements":{"elements":{
                  "title":{"name":"text","textBlock":[{"text":"用户登录注册时序图"}]},
                  "life1":{"name":"uml2_5_sequence_life_line","props":{"x":100},"textBlock":[{"text":"用户"}]},
                  "life2":{"name":"uml2_5_sequence_life_line","props":{"x":300},"textBlock":[{"text":"登录服务"}]},
                  "msg":{"name":"linker","text":"提交登录请求","from":{"x":110},"to":{"x":310},"points":[{"y":120}]}
                }}}}
                """;
        AttachmentView sequence = uploadAttachment("login.pos", "application/json",
                sequencePos.getBytes(StandardCharsets.UTF_8));
        assertThat(sequence.kind()).isEqualTo("pos");
        assertThat(sequence.metadata()).containsEntry("posType", "sequence")
                .containsEntry("suggestedFormat", "drawio");
        DeliverableResult sequenceResult = client.post()
                .uri("/v1/attachments/" + sequence.attachmentId() + "/deliverables")
                .bodyValue(Map.of())
                .exchange().expectStatus().isOk()
                .expectBody(DeliverableResult.class).returnResult().getResponseBody();
        assertThat(sequenceResult).isNotNull();
        assertThat(sequenceResult.format()).isEqualTo("drawio");
        byte[] sequenceBytes = client.get()
                .uri("/v1/artifacts/" + sequenceResult.artifactId() + "/content")
                .exchange().expectStatus().isOk()
                .expectBody(byte[].class).returnResult().getResponseBody();
        assertThat(new String(sequenceBytes, StandardCharsets.UTF_8))
                .contains("<mxfile").contains("提交登录请求").contains("登录服务");

        String mindmapPos = """
                {"diagram":{"elements":{"title":"东京旅游攻略","structure":"mind_right","children":[
                  {"title":"行前准备","children":[{"title":"签证"},{"title":"交通卡"}]},
                  {"title":"每日行程","children":[{"title":"浅草寺"}]}
                ]}}}
                """;
        AttachmentView mindmap = uploadAttachment("tokyo.pos", "application/json",
                mindmapPos.getBytes(StandardCharsets.UTF_8));
        assertThat(mindmap.kind()).isEqualTo("pos");
        assertThat(mindmap.metadata()).containsEntry("posType", "mindmap")
                .containsEntry("suggestedFormat", "markdown");
        DeliverableResult mindmapResult = client.post()
                .uri("/v1/attachments/" + mindmap.attachmentId() + "/deliverables")
                .bodyValue(Map.of())
                .exchange().expectStatus().isOk()
                .expectBody(DeliverableResult.class).returnResult().getResponseBody();
        assertThat(mindmapResult).isNotNull();
        assertThat(mindmapResult.format()).isEqualTo("markdown");
        byte[] mindmapBytes = client.get()
                .uri("/v1/artifacts/" + mindmapResult.artifactId() + "/content")
                .exchange().expectStatus().isOk()
                .expectBody(byte[].class).returnResult().getResponseBody();
        assertThat(new String(mindmapBytes, StandardCharsets.UTF_8))
                .contains("东京旅游攻略").contains("浅草寺");
    }

    @Test
    @Order(18)
    void attachmentUploadParsesContextAndConvertsToDeliverable() {
        String attachmentText = "AutoBot 附件内容：v1 发布说明需要增加 FAQ 与升级步骤。\n";
        AttachmentView textAttachment = uploadAttachment("notes.md", "text/markdown",
                attachmentText.getBytes(StandardCharsets.UTF_8));
        assertThat(textAttachment.kind()).isEqualTo("text");
        assertThat(textAttachment.textPreview()).contains("AutoBot 附件内容");
        assertThat(textAttachment.textLength()).isGreaterThan(10);

        if (builtinBots == null) {
            PageResult<BuiltinBotView> page = client.get().uri("/v1/builtin-bots")
                    .exchange().expectStatus().isOk()
                    .expectBody(new ParameterizedTypeReference<PageResult<BuiltinBotView>>() {
                    }).returnResult().getResponseBody();
            builtinBots = page == null ? List.of() : page.items();
        }
        BuiltinBotView markdownBot = builtinBots.stream()
                .filter(bot -> "markdown".equals(bot.format())).findFirst().orElseThrow();
        Conversation conversation = client.post()
                .uri("/v1/bots/" + markdownBot.botId() + "/chats")
                .bodyValue(Map.of("title", "附件上下文测试"))
                .exchange().expectStatus().isOk()
                .expectBody(Conversation.class).returnResult().getResponseBody();
        assertThat(conversation).isNotNull();
        ChatTurnResult turn = client.post()
                .uri("/v1/chats/" + conversation.conversationId() + "/messages")
                .bodyValue(Map.of("content", "请根据附件生成摘要",
                        "attachmentIds", List.of(textAttachment.attachmentId())))
                .exchange().expectStatus().isOk()
                .expectBody(ChatTurnResult.class).returnResult().getResponseBody();
        assertThat(turn).isNotNull();
        awaitTask(turn.taskIds().get(0), Duration.ofSeconds(30));
        var task = client.get().uri("/v1/tasks/" + turn.taskIds().get(0))
                .exchange().expectStatus().isOk()
                .expectBody(com.example.grokbot.agent.domain.AgentTask.class)
                .returnResult().getResponseBody();
        assertThat(task).isNotNull();
        assertThat(task.goal()).doesNotContain("AutoBot 附件内容");
        assertThat(task.context()).containsKey("attachmentIds");
        Map<?, ?> attachmentPreview = client
                .get().uri("/v1/tasks/" + turn.taskIds().get(0) + "/context")
                .exchange().expectStatus().isOk()
                .expectBody(Map.class).returnResult().getResponseBody();
        assertThat(attachmentPreview).isNotNull();
        assertThat(String.valueOf(attachmentPreview.get("contextBlock")))
                .contains("AutoBot 附件内容");

        DeliverableResult converted = client.post()
                .uri("/v1/attachments/" + textAttachment.attachmentId() + "/deliverables")
                .bodyValue(Map.of("format", "markdown", "title", "附件转交付物"))
                .exchange().expectStatus().isOk()
                .expectBody(DeliverableResult.class).returnResult().getResponseBody();
        assertThat(converted).isNotNull();
        byte[] convertedBytes = client.get()
                .uri("/v1/artifacts/" + converted.artifactId() + "/content")
                .exchange().expectStatus().isOk()
                .expectBody(byte[].class).returnResult().getResponseBody();
        assertThat(new String(convertedBytes, StandardCharsets.UTF_8))
                .contains("AutoBot 附件内容");

        byte[] tinyPng = Base64.getDecoder().decode(
                "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mP8/x8AAusB9Wl2n1cAAAAASUVORK5CYII=");
        AttachmentView imageAttachment = uploadAttachment("pixel.png", "image/png", tinyPng);
        assertThat(imageAttachment.kind()).isEqualTo("image");
        assertThat(imageAttachment.metadata()).containsKeys("width", "height");
        DeliverableResult imageResult = client.post()
                .uri("/v1/attachments/" + imageAttachment.attachmentId() + "/deliverables")
                .bodyValue(Map.of("format", "html", "title", "图片交付物"))
                .exchange().expectStatus().isOk()
                .expectBody(DeliverableResult.class).returnResult().getResponseBody();
        assertThat(imageResult).isNotNull();
        byte[] imageBytes = client.get()
                .uri("/v1/artifacts/" + imageResult.artifactId() + "/content")
                .exchange().expectStatus().isOk()
                .expectBody(byte[].class).returnResult().getResponseBody();
        assertThat(new String(imageBytes, StandardCharsets.UTF_8))
                .contains("data:image/png;base64");
    }

    private AttachmentView uploadAttachment(String name, String mimeType, byte[] bytes) {
        MultipartBodyBuilder builder = new MultipartBodyBuilder();
        builder.part("file", new ByteArrayResource(bytes))
                .filename(name)
                .contentType(MediaType.parseMediaType(mimeType));
        return client.post().uri("/v1/attachments")
                .contentType(MediaType.MULTIPART_FORM_DATA)
                .body(BodyInserters.fromMultipartData(builder.build()))
                .exchange().expectStatus().isOk()
                .expectBody(AttachmentView.class).returnResult().getResponseBody();
    }

    @Test
    @Order(17)
    void aiEditConversationUpdatesSameArtifactVersion() {
        DeliverableResult result = client.post().uri("/v1/deliverables")
                .bodyValue(Map.of(
                        "format", "markdown",
                        "prompt", "生成 AI 对话编辑测试文档",
                        "title", "AI 对话编辑测试"))
                .exchange().expectStatus().isOk()
                .expectBody(DeliverableResult.class).returnResult().getResponseBody();
        assertThat(result).isNotNull();
        Artifact base = client.get().uri("/v1/artifacts/" + result.artifactId())
                .exchange().expectStatus().isOk()
                .expectBody(Artifact.class).returnResult().getResponseBody();
        assertThat(base).isNotNull();

        AiEditRun started = client.post()
                .uri("/v1/artifacts/" + result.artifactId() + "/ai-edits")
                .bodyValue(Map.of("instruction", "把标题改短，并增加 FAQ 章节"))
                .exchange().expectStatus().isOk()
                .expectBody(AiEditRun.class).returnResult().getResponseBody();
        assertThat(started).isNotNull();
        assertThat(started.status()).isEqualTo("RUNNING");
        assertThat(started.artifactId()).isEqualTo(result.artifactId());
        assertThat(started.taskId()).startsWith("task_");

        AiEditRun finished = awaitAiEdit(result.artifactId(), started.editId(),
                Duration.ofSeconds(90));
        assertThat(finished.status()).isEqualTo("SUCCEEDED");
        assertThat(finished.artifactId()).isEqualTo(result.artifactId());
        assertThat(finished.newVersion()).isGreaterThan(base.version());

        Artifact updated = client.get().uri("/v1/artifacts/" + result.artifactId())
                .exchange().expectStatus().isOk()
                .expectBody(Artifact.class).returnResult().getResponseBody();
        assertThat(updated).isNotNull();
        assertThat(updated.version()).isEqualTo(finished.newVersion());
        assertThat(updated.metadata()).containsEntry("editedBy", "ai");

        byte[] content = client.get().uri("/v1/artifacts/" + result.artifactId() + "/content")
                .exchange().expectStatus().isOk()
                .expectBody(byte[].class).returnResult().getResponseBody();
        assertThat(content).isNotEmpty();

        PageResult<Artifact> aiTaskArtifacts = client.get()
                .uri("/v1/artifacts?taskId=" + finished.taskId())
                .exchange().expectStatus().isOk()
                .expectBody(new ParameterizedTypeReference<PageResult<Artifact>>() {
                }).returnResult().getResponseBody();
        assertThat(aiTaskArtifacts).isNotNull();
        assertThat(aiTaskArtifacts.items()).isEmpty();

        client.post().uri("/v1/artifacts/" + result.artifactId() + "/ai-edits")
                .bodyValue(Map.of())
                .exchange().expectStatus().isBadRequest();
    }

    @Test
    @Order(16)
    void localMcpPreviewAndEditToolsWorkOnDeliverables() {
        DeliverableResult result = client.post().uri("/v1/deliverables")
                .bodyValue(Map.of(
                        "format", "markdown",
                        "prompt", "生成本地 MCP 工具测试文档",
                        "title", "本地 MCP 工具测试"))
                .exchange().expectStatus().isOk()
                .expectBody(DeliverableResult.class).returnResult().getResponseBody();
        assertThat(result).isNotNull();

        var preview = client.post().uri("/v1/tools/deliverable.preview/invoke")
                .bodyValue(Map.of("arguments", Map.of("artifactId", result.artifactId())))
                .exchange().expectStatus().isOk()
                .expectBody(com.example.grokbot.tool.domain.ToolExecutionResult.class)
                .returnResult().getResponseBody();
        assertThat(preview).isNotNull();
        assertThat(preview.success()).isTrue();
        assertThat(preview.output()).isInstanceOf(Map.class);
        Map<?, ?> output = (Map<?, ?>) preview.output();
        assertThat(output.get("format")).isEqualTo("markdown");
        assertThat(output.get("valid")).isEqualTo(true);
        assertThat(output.get("previewMode")).isEqualTo("local");

        String edited = "# 本地 MCP 编辑完成\n\n由 deliverable.edit 工具保存的新版本。\n";
        var edit = client.post().uri("/v1/tools/deliverable.edit/invoke")
                .bodyValue(Map.of("arguments", Map.of(
                        "artifactId", result.artifactId(),
                        "content", edited,
                        "note", "local mcp tool edit")))
                .exchange().expectStatus().isOk()
                .expectBody(com.example.grokbot.tool.domain.ToolExecutionResult.class)
                .returnResult().getResponseBody();
        assertThat(edit).isNotNull();
        assertThat(edit.success()).isTrue();
        Map<?, ?> editOutput = (Map<?, ?>) edit.output();
        assertThat(editOutput.get("artifactId")).isEqualTo(result.artifactId());
        assertThat((Number) editOutput.get("version")).isNotNull();
        assertThat(((Number) editOutput.get("version")).intValue()).isGreaterThan(1);

        byte[] bytes = client.get().uri("/v1/artifacts/" + result.artifactId() + "/content")
                .exchange().expectStatus().isOk()
                .expectBody(byte[].class).returnResult().getResponseBody();
        assertThat(new String(bytes, StandardCharsets.UTF_8)).isEqualTo(edited);

        PageResult<com.example.grokbot.tool.domain.ToolDefinition> tools = client.get()
                .uri("/v1/tools?category=MCP").exchange().expectStatus().isOk()
                .expectBody(new ParameterizedTypeReference<
                        PageResult<com.example.grokbot.tool.domain.ToolDefinition>>() {
                }).returnResult().getResponseBody();
        assertThat(tools).isNotNull();
        assertThat(tools.items()).extracting(com.example.grokbot.tool.domain.ToolDefinition::toolId)
                .contains("deliverable.preview", "deliverable.edit");
    }

    @Test
    @Order(15)
    void chatFollowUpInjectsPreviousArtifactIntoNextTask() {
        if (builtinBots == null) {
            PageResult<BuiltinBotView> page = client.get().uri("/v1/builtin-bots")
                    .exchange().expectStatus().isOk()
                    .expectBody(new ParameterizedTypeReference<PageResult<BuiltinBotView>>() {
                    }).returnResult().getResponseBody();
            builtinBots = page == null ? List.of() : page.items();
        }
        BuiltinBotView markdownBot = builtinBots.stream()
                .filter(bot -> "markdown".equals(bot.format()))
                .findFirst().orElseThrow();
        Conversation conversation = client.post()
                .uri("/v1/bots/" + markdownBot.botId() + "/chats")
                .bodyValue(Map.of("title", "连续对话集成测试"))
                .exchange().expectStatus().isOk()
                .expectBody(Conversation.class).returnResult().getResponseBody();
        assertThat(conversation).isNotNull();

        ChatTurnResult first = client.post()
                .uri("/v1/chats/" + conversation.conversationId() + "/messages")
                .bodyValue(Map.of("content", "生成一份 v1 发布说明 Markdown 文档"))
                .exchange().expectStatus().isOk()
                .expectBody(ChatTurnResult.class).returnResult().getResponseBody();
        assertThat(first).isNotNull();
        assertThat(first.taskIds()).isNotEmpty();
        awaitTask(first.taskIds().get(0), Duration.ofSeconds(30));
        List<Artifact> firstArtifacts = awaitArtifacts(first.taskIds().get(0), Duration.ofSeconds(20));
        assertThat(firstArtifacts).isNotEmpty();
        String baseArtifactId = firstArtifacts.get(0).artifactId();

        ChatTurnResult second = client.post()
                .uri("/v1/chats/" + conversation.conversationId() + "/messages")
                .bodyValue(Map.of("content", "把上一版交付物的标题改短，并增加 FAQ 章节"))
                .exchange().expectStatus().isOk()
                .expectBody(ChatTurnResult.class).returnResult().getResponseBody();
        assertThat(second).isNotNull();
        assertThat(second.taskIds()).isNotEmpty();
        awaitTask(second.taskIds().get(0), Duration.ofSeconds(30));
        com.example.grokbot.agent.domain.AgentTask secondTask = client.get()
                .uri("/v1/tasks/" + second.taskIds().get(0))
                .exchange().expectStatus().isOk()
                .expectBody(com.example.grokbot.agent.domain.AgentTask.class)
                .returnResult().getResponseBody();
        assertThat(secondTask).isNotNull();
        assertThat(secondTask.goal()).contains("上一版交付物").contains("FAQ");
        assertThat(secondTask.context()).containsEntry("previousArtifactId", baseArtifactId);
        assertThat(secondTask.context()).containsEntry("conversationId", conversation.conversationId());
        assertThat(secondTask.context()).containsKey("previousArtifactIds");

        // The main execution chain must actually assemble the context (history + prior artifact).
        PageResult<com.example.grokbot.agent.domain.AgentRun> runs = client
                .get().uri("/v1/tasks/" + second.taskIds().get(0) + "/runs")
                .exchange().expectStatus().isOk()
                .expectBody(new ParameterizedTypeReference<
                        PageResult<com.example.grokbot.agent.domain.AgentRun>>() {
                }).returnResult().getResponseBody();
        assertThat(runs).isNotNull();
        assertThat(runs.items()).isNotEmpty();
        var usage = runs.items().get(0).usage();
        assertThat(usage).containsKeys("contextTokens", "recentMessageCount", "artifactCount");
        assertThat(((Number) usage.get("recentMessageCount")).intValue()).isGreaterThan(0);
        assertThat(((Number) usage.get("artifactCount")).intValue()).isEqualTo(1);

        // Debug preview returns the exact assembled prompt context.
        Map<?, ?> preview = client.get()
                .uri("/v1/tasks/" + second.taskIds().get(0) + "/context")
                .exchange().expectStatus().isOk()
                .expectBody(Map.class).returnResult().getResponseBody();
        assertThat(preview).isNotNull();
        assertThat(String.valueOf(preview.get("contextBlock")))
                .contains("本会话交付物")
                .contains(baseArtifactId);
        assertThat(preview.get("contextMetrics")).isInstanceOf(Map.class);
    }

    @Test
    @Order(5)
    void servesTheIntegrationConsole() {
        byte[] page = client.get().uri("/").exchange()
                .expectStatus().isOk()
                .expectHeader().contentTypeCompatibleWith(org.springframework.http.MediaType.TEXT_HTML)
                .expectBody(byte[].class)
                .returnResult().getResponseBody();
        String html = new String(page, StandardCharsets.UTF_8);
        assertThat(html).contains("AutoBot").contains("联调");
        client.get().uri("/console").exchange()
                .expectStatus().is3xxRedirection();
    }

    private AiEditRun awaitAiEdit(String artifactId, String editId, Duration timeout) {
        Instant deadline = Instant.now().plus(timeout);
        while (Instant.now().isBefore(deadline)) {
            AiEditRun run = client.get()
                    .uri("/v1/artifacts/" + artifactId + "/ai-edits/" + editId)
                    .exchange().expectStatus().isOk()
                    .expectBody(AiEditRun.class).returnResult().getResponseBody();
            if (run != null && ("SUCCEEDED".equals(run.status())
                    || "FAILED".equals(run.status()))) {
                return run;
            }
            sleep(300);
        }
        throw new AssertionError("AI edit did not finish: " + editId);
    }

    private BrainRunView awaitBrain(String brainRunId, Duration timeout) {
        Instant deadline = Instant.now().plus(timeout);
        while (Instant.now().isBefore(deadline)) {
            BrainRunView run = client.get().uri("/v1/brain/runs/" + brainRunId).exchange()
                    .expectStatus().isOk()
                    .expectBody(BrainRunView.class)
                    .returnResult().getResponseBody();
            if (run != null && ("SUCCEEDED".equals(run.status())
                    || "FAILED".equals(run.status()))) {
                return run;
            }
            sleep(300);
        }
        throw new AssertionError("Brain run did not finish: " + brainRunId);
    }

    private EnsembleRun awaitEnsemble(String ensembleId, Duration timeout) {
        Instant deadline = Instant.now().plus(timeout);
        while (Instant.now().isBefore(deadline)) {
            EnsembleRun run = client.get().uri("/v1/ensembles/" + ensembleId).exchange()
                    .expectStatus().isOk()
                    .expectBody(EnsembleRun.class)
                    .returnResult().getResponseBody();
            if (run != null && run.finished()) {
                return run;
            }
            sleep(300);
        }
        throw new AssertionError("Ensemble did not finish: " + ensembleId);
    }

    private void awaitTask(String taskId, Duration timeout) {
        Instant deadline = Instant.now().plus(timeout);
        while (Instant.now().isBefore(deadline)) {
            var task = client.get().uri("/v1/tasks/" + taskId).exchange()
                    .expectStatus().isOk()
                    .expectBody(com.example.grokbot.agent.domain.AgentTask.class)
                    .returnResult().getResponseBody();
            if (task != null && task.status().isTerminal()) {
                assertThat(task.status().name()).isEqualTo("SUCCEEDED");
                return;
            }
            sleep(150);
        }
        throw new AssertionError("Task did not finish: " + taskId);
    }

    private List<Artifact> awaitArtifacts(String taskId, Duration timeout) {
        Instant deadline = Instant.now().plus(timeout);
        while (Instant.now().isBefore(deadline)) {
            PageResult<Artifact> page = client.get().uri("/v1/artifacts?taskId=" + taskId)
                    .exchange().expectStatus().isOk()
                    .expectBody(new ParameterizedTypeReference<PageResult<Artifact>>() {
                    })
                    .returnResult().getResponseBody();
            if (page != null && !page.items().isEmpty()) {
                return page.items();
            }
            sleep(200);
        }
        return List.of();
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