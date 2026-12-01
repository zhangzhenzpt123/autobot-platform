package com.example.grokbot.context;

import static org.assertj.core.api.Assertions.assertThat;

import com.example.grokbot.agent.domain.AgentExecutionContext;
import com.example.grokbot.agent.domain.AgentTask;
import com.example.grokbot.agent.support.TestFixtures;
import com.example.grokbot.artifact.ArtifactService;
import com.example.grokbot.artifact.domain.Artifact;
import com.example.grokbot.attachment.Attachment;
import com.example.grokbot.attachment.AttachmentService;
import com.example.grokbot.chat.domain.ChatMessage;
import com.example.grokbot.chat.repository.ChatMessageRepositoryAdapter;
import com.example.grokbot.common.enums.ArtifactType;
import com.example.grokbot.common.enums.MemoryLayer;
import com.example.grokbot.common.enums.MemoryType;
import com.example.grokbot.common.enums.MessageRole;
import com.example.grokbot.common.enums.TaskStatus;
import com.example.grokbot.common.util.Texts;
import com.example.grokbot.infrastructure.persistence.InMemoryDocumentStore;
import com.example.grokbot.memory.MemoryService;
import com.example.grokbot.memory.domain.AgentMemory;
import com.example.grokbot.memory.domain.MemoryQuery;
import com.example.grokbot.memory.domain.MemoryScope;
import com.example.grokbot.memory.domain.MemoryWriteCommand;
import com.example.grokbot.tool.TestProviders;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;

/** The assembler must actually put history, memory, deliverables and attachments into the prompt. */
class DefaultAgentContextAssemblerTest {

    private static final String USER = "user-1";
    private static final String BOT = "bot-1";
    private static final String CONV = "conv-1";

    private final InMemoryDocumentStore store = new InMemoryDocumentStore();
    private final ChatMessageRepositoryAdapter messages = new ChatMessageRepositoryAdapter(store);
    private final ConversationSummaryRepository summaries =
            new DocumentConversationSummaryRepository(store);
    private final ContextBudgetProperties properties = new ContextBudgetProperties();

    @Test
    void rendersSummaryRecentTurnsMemoryEarlierAttachmentsAndDeliverable() {
        Instant base = Instant.parse("2026-01-01T00:00:00Z");
        for (int i = 0; i < 16; i++) {
            messages.append(new ChatMessage("m" + i, CONV, USER, BOT, null,
                    i % 2 == 0 ? MessageRole.USER : MessageRole.ASSISTANT,
                    "history message " + i + " about the weekly report", Map.of(),
                    base.plusSeconds(i * 60L))).block();
        }
        summaries.save(new ConversationSummary("csum-1", USER, BOT, CONV,
                "用户要求输出一份中文周报，保留标题与 FAQ 章节。",
                List.of("周报必须使用中文", "标题不得超过 20 字"), List.of("补充 FAQ"),
                List.of("art-1"), "m9", 10, base, base.plusSeconds(9 * 60L),
                base, base)).block();

        Attachment previous = attachment("att-prev", "old-notes.md",
                "PREVIOUS_ATTACHMENT_BODY：上一轮上传的客户名单与指标。");
        Attachment current = attachment("att-current", "new-notes.md",
                "CURRENT_ATTACHMENT_BODY：本轮新增的三个指标。");
        Artifact artifact = new Artifact("art-1", USER, BOT, "task-old", "run-old", "weekly.md",
                "text/markdown", ArtifactType.DOCUMENT, 120, "key", 3, "checksum",
                Map.of("deliverableFormat", "markdown"), base, base);
        String artifactBody = "# 周报 v3\n\n## 概览\n正文……\n\n## 结论\n请保留 FAQ。";

        AgentMemory memory = new AgentMemory("mem-1", USER, BOT, null, null, null,
                MemoryType.PREFERENCE, MemoryLayer.SEMANTIC, "用户偏好：周报使用中文并配图表。",
                null, Map.of("source", "memory-extraction", "confidence", 0.9), List.of("preference"),
                0.9, 3, base, base, base);

        Map<String, Object> metadata = new LinkedHashMap<>();
        metadata.put("messageId", "m99");
        metadata.put("attachmentIds", List.of("att-current"));
        metadata.put("conversationAttachmentIds", List.of("att-prev", "att-current"));
        metadata.put("previousArtifactIds", List.of("art-1"));
        metadata.put("deepseekSources", List.of(Map.of("title", "DeepSeek",
                "url", "https://example.com", "snippet", "最新模型发布")));
        String goal = "继续修改周报";
        AgentExecutionContext context = TestFixtures.context(goal, metadata);
        AgentTask task = TestFixtures.task("task-1", null, TaskStatus.RUNNING, null);

        DefaultAgentContextAssembler assembler = new DefaultAgentContextAssembler(
                TestProviders.provider(messages),
                TestProviders.provider(new DefaultConversationSummaryService(messages, summaries,
                        TestProviders.empty(), properties)),
                TestProviders.provider(new FakeMemoryService(List.of(memory))),
                TestProviders.provider(new FakeArtifactService(artifact,
                        artifactBody.getBytes(StandardCharsets.UTF_8))),
                TestProviders.provider(new FakeAttachmentService(List.of(previous, current))),
                properties);

        StepVerifier.create(assembler.assemble(task, context))
                .assertNext(assembled -> {
                    String text = assembled.text();
                    assertThat(text).contains("会话滚动摘要");
                    assertThat(text).contains("周报必须使用中文");
                    assertThat(text).contains("最近对话");
                    assertThat(text).contains("history message 15");
                    assertThat(text).contains("本会话交付物");
                    assertThat(text).contains("上一版交付物：weekly.md");
                    assertThat(text).contains("## 概览");
                    assertThat(text).contains("请保留 FAQ");
                    assertThat(text).contains("此前轮次上传：old-notes.md");
                    assertThat(text).contains("PREVIOUS_ATTACHMENT_BODY");
                    assertThat(text).contains("本轮上传：new-notes.md");
                    // Current attachment bodies live in the labelled context section, never in
                    // the goal, so the model can distinguish the request from reference material.
                    assertThat(text).contains("CURRENT_ATTACHMENT_BODY");
                    assertThat(text).contains("Long-term memory");
                    assertThat(text).contains("用户偏好：周报使用中文并配图表");
                    assertThat(text).contains("实时搜索结果");
                    assertThat(assembled.totalTokens()).isLessThanOrEqualTo(assembled.budgetTokens());
                    assertThat(assembled.statistics()).containsEntry("artifactCount", 1)
                            .containsEntry("attachmentCount", 2)
                            .containsEntry("memoryHits", 1);
                })
                .verifyComplete();
    }

    @Test
    void emptyConversationOnlyRendersWhatExists() {
        DefaultAgentContextAssembler assembler = new DefaultAgentContextAssembler(
                TestProviders.provider(messages), TestProviders.empty(),
                TestProviders.empty(), TestProviders.empty(), TestProviders.empty(), properties);
        AgentTask task = TestFixtures.task("task-2", null, TaskStatus.RUNNING, null);
        StepVerifier.create(assembler.assemble(task, TestFixtures.context("hello", Map.of())))
                .assertNext(assembled -> assertThat(assembled.isEmpty()).isTrue())
                .verifyComplete();
    }

    private static Attachment attachment(String id, String name, String text) {
        return new Attachment(id, USER, name, "text/markdown", text.length(), "text",
                "key/" + id, "摘要 " + name, text, Map.of(), Instant.now());
    }

    private static final class FakeAttachmentService implements AttachmentService {
        private final Map<String, Attachment> byId = new LinkedHashMap<>();

        private FakeAttachmentService(List<Attachment> attachments) {
            attachments.forEach(attachment -> byId.put(attachment.attachmentId(), attachment));
        }

        @Override
        public Mono<Attachment> upload(String userId, String name, String mimeType, byte[] content) {
            return Mono.empty();
        }

        @Override
        public Mono<Attachment> get(String userId, String attachmentId) {
            return Mono.justOrEmpty(byId.get(attachmentId));
        }

        @Override
        public Mono<byte[]> download(String userId, String attachmentId) {
            return Mono.just(new byte[0]);
        }

        @Override
        public Mono<com.example.grokbot.attachment.AttachmentView> view(String userId,
                String attachmentId) {
            return Mono.empty();
        }

        @Override
        public Mono<AttachmentContext> contextFor(String userId, List<String> attachmentIds) {
            return Mono.just(new AttachmentContext("", List.of(), List.of(), List.of()));
        }
    }

    private static final class FakeArtifactService implements ArtifactService {
        private final Map<String, Artifact> artifacts = new LinkedHashMap<>();
        private final Map<String, byte[]> contents = new LinkedHashMap<>();

        private FakeArtifactService(Artifact artifact, byte[] content) {
            artifacts.put(artifact.artifactId(), artifact);
            contents.put(artifact.artifactId(), content);
        }

        @Override
        public Mono<Artifact> create(ArtifactCreateCommand command) {
            return Mono.empty();
        }

        @Override
        public Mono<Artifact> get(String userId, String artifactId) {
            return Mono.justOrEmpty(artifacts.get(artifactId));
        }

        @Override
        public Flux<Artifact> findByTask(String userId, String taskId) {
            return Flux.empty();
        }

        @Override
        public Flux<Artifact> findByBot(String userId, String botId, int limit, int offset) {
            return Flux.empty();
        }

        @Override
        public Mono<byte[]> download(String userId, String artifactId) {
            return Mono.justOrEmpty(contents.get(artifactId));
        }

        @Override
        public Mono<Artifact> newVersion(String userId, String artifactId, byte[] content,
                Map<String, Object> metadata) {
            return Mono.empty();
        }
    }

    private static final class FakeMemoryService implements MemoryService {
        private final List<AgentMemory> memories;

        private FakeMemoryService(List<AgentMemory> memories) {
            this.memories = memories;
        }

        @Override
        public Mono<List<AgentMemory>> recall(MemoryQuery query) {
            return Mono.just(memories);
        }

        @Override
        public Mono<Void> remember(MemoryWriteCommand command) {
            return Mono.empty();
        }

        @Override
        public Mono<Void> forgetByScope(MemoryScope scope) {
            return Mono.empty();
        }

        @Override
        public Mono<String> renderContext(MemoryQuery query) {
            return Mono.just("");
        }
    }
}
