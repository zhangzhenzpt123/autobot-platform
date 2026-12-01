package com.example.grokbot.context;

import com.example.grokbot.agent.domain.AgentExecutionContext;
import com.example.grokbot.agent.domain.AgentTask;
import com.example.grokbot.artifact.ArtifactService;
import com.example.grokbot.artifact.domain.Artifact;
import com.example.grokbot.attachment.Attachment;
import com.example.grokbot.attachment.AttachmentService;
import com.example.grokbot.chat.domain.ChatMessage;
import com.example.grokbot.chat.repository.ChatMessageRepository;
import com.example.grokbot.common.enums.MessageRole;
import com.example.grokbot.common.util.Texts;
import com.example.grokbot.memory.MemoryService;
import com.example.grokbot.memory.domain.AgentMemory;
import com.example.grokbot.memory.domain.MemoryQuery;
import com.example.grokbot.memory.recall.MemoryContextRenderer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

/**
 * Default single context assembler.
 *
 * <p>It splits one prompt into independently budgeted sections (rolling summary + pinned facts,
 * recent turns, previous deliverables, attachments, long term memory, web sources) and renders them
 * in a stable order so the stable prefix stays cache friendly while dynamic recall goes last. The
 * current user request is not part of the budget: {@code AgentRuntimeSupport} renders it verbatim.
 *
 * <p>Every source is optional and failure tolerant. A missing artifact service, chat repository or
 * memory engine degrades to an empty section instead of failing the run.
 */
@Component
public class DefaultAgentContextAssembler implements AgentContextAssembler {

    private static final Logger log = LoggerFactory.getLogger(DefaultAgentContextAssembler.class);
    private static final int PROMPT_OVERHEAD_TOKENS = 160;
    private static final MemoryContextRenderer MEMORY_RENDERER = new MemoryContextRenderer();

    private final ObjectProvider<ChatMessageRepository> chatMessages;
    private final ObjectProvider<ConversationSummaryService> conversationSummaries;
    private final ObjectProvider<MemoryService> memoryService;
    private final ObjectProvider<ArtifactService> artifactService;
    private final ObjectProvider<AttachmentService> attachmentService;
    private final ContextBudgetProperties properties;

    public DefaultAgentContextAssembler(ObjectProvider<ChatMessageRepository> chatMessages,
            ObjectProvider<ConversationSummaryService> conversationSummaries,
            ObjectProvider<MemoryService> memoryService,
            ObjectProvider<ArtifactService> artifactService,
            ObjectProvider<AttachmentService> attachmentService,
            ContextBudgetProperties properties) {
        this.chatMessages = chatMessages;
        this.conversationSummaries = conversationSummaries;
        this.memoryService = memoryService;
        this.artifactService = artifactService;
        this.attachmentService = attachmentService;
        this.properties = properties;
    }

    @Override
    public Mono<AssembledContext> assemble(AgentTask task, AgentExecutionContext base) {
        if (task == null || base == null || !properties.isEnabled()) {
            return Mono.just(AssembledContext.empty());
        }
        Map<String, Object> metadata = base.metadata();
        String conversationId = firstNonBlank(base.conversationId(), string(metadata.get("conversationId")));
        String currentMessageId = string(metadata.get("messageId"));
        Mono<Optional<ConversationSummary>> summary = loadSummary(base, conversationId);
        Mono<List<ChatMessage>> recent = loadRecent(conversationId, currentMessageId);

        // Recall query expansion needs the summary and the last turns, so memory loading is
        // sequenced after them. This makes short follow-ups like "继续" retrieve the right facts.
        return Mono.zip(summary, recent).flatMap(history -> {
            ConversationSummary latestSummary = history.getT1().orElse(null);
            List<ChatMessage> recentMessages = history.getT2();
            String recallQuery = recallQuery(task, base, latestSummary, recentMessages);
            Mono<List<AgentMemory>> memories = loadMemories(base, conversationId, recallQuery);
            Mono<List<ArtifactRef>> artifacts = loadArtifacts(base, metadata);
            Mono<List<AttachmentRef>> attachments = loadAttachments(base, metadata);
            return Mono.zip(memories, artifacts, attachments)
                    .map(tuple -> render(base, task, conversationId, history.getT1(),
                            recentMessages, tuple.getT1(), tuple.getT2(), tuple.getT3()));
        })
                .onErrorResume(error -> {
                    log.warn("Context assembly failed for task {}, falling back to legacy context: {}",
                            task.taskId(), error.toString());
                    return Mono.just(AssembledContext.empty());
                });
    }

    private Mono<Optional<ConversationSummary>> loadSummary(AgentExecutionContext base,
            String conversationId) {
        ConversationSummaryService service = conversationSummaries.getIfAvailable();
        if (service == null || Texts.isBlank(conversationId) || Texts.isBlank(base.userId())) {
            return Mono.just(Optional.empty());
        }
        return service.latest(base.userId(), base.botId(), conversationId)
                .map(Optional::of)
                .defaultIfEmpty(Optional.empty())
                .onErrorResume(error -> {
                    log.debug("Conversation summary lookup failed: {}", error.toString());
                    return Mono.just(Optional.empty());
                });
    }

    private Mono<List<ChatMessage>> loadRecent(String conversationId, String currentMessageId) {
        ChatMessageRepository repository = chatMessages.getIfAvailable();
        if (repository == null || Texts.isBlank(conversationId)) {
            return Mono.just(List.of());
        }
        int limit = Math.max(8, properties.getRecentMessages() + 8);
        return repository.findRecent(conversationId, limit)
                .filter(message -> message.content() != null && !message.content().isBlank())
                .filter(message -> currentMessageId == null
                        || !currentMessageId.equals(message.messageId()))
                .collectList()
                .onErrorResume(error -> {
                    log.debug("Recent message lookup failed: {}", error.toString());
                    return Mono.just(List.of());
                });
    }

    private Mono<List<AgentMemory>> loadMemories(AgentExecutionContext base, String conversationId,
            String recallQuery) {
        MemoryService service = memoryService.getIfAvailable();
        if (service == null || Texts.isBlank(base.userId())) {
            return Mono.just(List.of());
        }
        int memoryTokens = sectionBudget(properties.getMemoryShare());
        int charBudget = Math.max(800, memoryTokens * 4);
        MemoryQuery query = MemoryQuery.forConversation(base.userId(), base.botId(), conversationId,
                recallQuery, Math.max(4, properties.getMemoryLimit()), charBudget);
        return service.recall(query)
                .onErrorResume(error -> {
                    log.debug("Memory recall failed during context assembly: {}", error.toString());
                    return Mono.just(List.of());
                });
    }

    private Mono<List<ArtifactRef>> loadArtifacts(AgentExecutionContext base,
            Map<String, Object> metadata) {
        ArtifactService service = artifactService.getIfAvailable();
        if (service == null || Texts.isBlank(base.userId())) {
            return Mono.just(List.of());
        }
        List<String> ids = stringList(metadata.get("previousArtifactIds"));
        if (ids.isEmpty()) {
            String single = string(metadata.get("previousArtifactId"));
            if (!Texts.isBlank(single)) {
                ids = List.of(single);
            }
        }
        if (ids.isEmpty()) {
            return Mono.just(List.of());
        }
        List<String> effective = ids;
        int limit = Math.max(1, properties.getArtifactMaxItems()) + 6;
        return Flux.fromIterable(new LinkedHashSet<>(effective))
                .take(limit)
                .concatMap(id -> service.get(base.userId(), id)
                        .flatMap(artifact -> loadArtifactContent(base.userId(), service, artifact))
                        .onErrorResume(error -> {
                            log.debug("Unable to load artifact {} for context: {}", id,
                                    error.toString());
                            return Mono.empty();
                        }))
                .collectList()
                .onErrorResume(error -> Mono.just(List.of()));
    }

    private Mono<ArtifactRef> loadArtifactContent(String userId, ArtifactService service,
            Artifact artifact) {
        if (!ContextMedia.isTextMime(artifact.mimeType())
                || artifact.sizeBytes() > Math.max(1024, properties.getArtifactMaxBytes())) {
            return Mono.just(new ArtifactRef(artifact, ""));
        }
        return service.download(userId, artifact.artifactId())
                .map(bytes -> new ArtifactRef(artifact,
                        new String(bytes, StandardCharsets.UTF_8)))
                .onErrorResume(error -> Mono.just(new ArtifactRef(artifact, "")));
    }

    private Mono<List<AttachmentRef>> loadAttachments(AgentExecutionContext base,
            Map<String, Object> metadata) {
        AttachmentService service = attachmentService.getIfAvailable();
        if (service == null || Texts.isBlank(base.userId())) {
            return Mono.just(List.of());
        }
        List<String> current = stringList(metadata.get("attachmentIds"));
        LinkedHashSet<String> ids = new LinkedHashSet<>(current);
        ids.addAll(stringList(metadata.get("conversationAttachmentIds")));
        if (ids.isEmpty()) {
            return Mono.just(List.of());
        }
        Set<String> currentIds = new LinkedHashSet<>(current);
        int limit = Math.max(1, properties.getAttachmentMaxItems()) + 6;
        return Flux.fromIterable(ids)
                .take(limit)
                .concatMap(id -> service.get(base.userId(), id)
                        .map(attachment -> new AttachmentRef(attachment, currentIds.contains(id)))
                        .onErrorResume(error -> {
                            log.debug("Unable to load attachment {} for context: {}", id,
                                    error.toString());
                            return Mono.empty();
                        }))
                .collectList()
                .onErrorResume(error -> Mono.just(List.of()));
    }

    private AssembledContext render(AgentExecutionContext base, AgentTask task,
            String conversationId, Optional<ConversationSummary> summary,
            List<ChatMessage> recent, List<AgentMemory> memories, List<ArtifactRef> artifacts,
            List<AttachmentRef> attachments) {
        int budget = Math.max(600, properties.getMaxTokens());
        int effective = Math.max(400, budget - PROMPT_OVERHEAD_TOKENS);

        List<Section> sections = new ArrayList<>();
        if (summary.isPresent()) {
            sections.add(new Section("summary",
                    renderSummary(summary.get(), share(effective, properties.getSummaryShare()))));
        }

        List<ChatMessage> window = recent;
        if (summary.isPresent() && summary.get().to() != null) {
            window = recent.stream()
                    .filter(message -> message.createdAt() != null
                            && message.createdAt().isAfter(summary.get().to()))
                    .toList();
        }
        sections.add(new Section("recent",
                renderRecent(window, share(effective, properties.getRecentShare()))));
        sections.add(new Section("artifact",
                renderArtifacts(artifacts, share(effective, properties.getArtifactShare()))));
        sections.add(new Section("attachment",
                renderAttachments(attachments, base.goal(),
                        share(effective, properties.getAttachmentShare()))));
        sections.add(new Section("memory",
                renderMemory(memories, share(effective, properties.getMemoryShare()))));
        sections.add(new Section("source", renderSources(base.metadata(),
                share(effective, properties.getSourceShare()))));

        fitToBudget(sections, budget);
        String text = join(sections);
        Map<String, Integer> sectionTokens = new LinkedHashMap<>();
        for (Section section : sections) {
            if (!section.text().isBlank()) {
                sectionTokens.put(section.name(), Texts.estimateTokens(section.text()));
            }
        }
        Map<String, Object> statistics = new LinkedHashMap<>();
        statistics.put("recentMessageCount", window.size());
        statistics.put("memoryHits", memories.size());
        statistics.put("artifactCount", artifacts.size());
        statistics.put("attachmentCount", attachments.size());
        statistics.put("summaryPresent", summary.isPresent());
        statistics.put("pinnedFactCount", summary.map(value -> value.pinnedFacts().size()).orElse(0));
        statistics.put("currentRequestTokens", Texts.estimateTokens(base.goal()));
        statistics.put("conversationId", conversationId == null ? "" : conversationId);
        statistics.put("taskId", task == null ? "" : task.taskId());
        return new AssembledContext(text, sectionTokens, Texts.estimateTokens(text), budget,
                statistics);
    }

    private String renderSummary(ConversationSummary summary, int budget) {
        String facts = renderFacts(summary.pinnedFacts());
        int factsTokens = Texts.estimateTokens(facts);
        StringBuilder open = new StringBuilder();
        int openTokens = 0;
        for (String item : summary.openItems()) {
            if (open.isEmpty()) {
                open.append("\n### 未完成事项\n");
            } else if (openTokens > Math.max(80, budget / 3)) {
                break;
            }
            String line = "- " + Texts.oneLine(item, 40) + "\n";
            open.append(line);
            openTokens += Texts.estimateTokens(line);
        }
        int summaryTokens = Math.max(60, budget - factsTokens - openTokens);
        StringBuilder block = new StringBuilder("## 会话滚动摘要（较早轮次的压缩，原文仍在消息记录中）\n");
        if (Texts.isBlank(summary.summary())) {
            block.append("- （暂无摘要）\n");
        } else {
            block.append(Texts.truncateToTokens(summary.summary(), summaryTokens)).append('\n');
        }
        if (!facts.isBlank()) {
            block.append('\n').append(facts);
        }
        if (!open.isEmpty()) {
            block.append(open);
        }
        return block.toString().strip();
    }

    private String renderFacts(List<String> facts) {
        if (facts == null || facts.isEmpty()) {
            return "";
        }
        StringBuilder block = new StringBuilder("### 固定约束与已确认事实（跨轮次保留，不得丢失）\n");
        int count = 0;
        for (String fact : facts) {
            if (count++ >= Math.max(4, properties.getPinnedFactsMax())) {
                break;
            }
            if (!Texts.isBlank(fact)) {
                block.append("- ").append(Texts.oneLine(fact, 60)).append('\n');
            }
        }
        return block.toString().strip();
    }

    private String renderRecent(List<ChatMessage> window, int budget) {
        if (window == null || window.isEmpty()) {
            return "";
        }
        int perMessage = Math.max(200, properties.getRecentMessageMaxChars());
        List<String> kept = new ArrayList<>();
        int used = 0;
        for (int i = window.size() - 1; i >= 0; i--) {
            ChatMessage message = window.get(i);
            String rendered = renderMessage(message, perMessage);
            int tokens = Texts.estimateTokens(rendered);
            if (used + tokens > budget && kept.size() >= 2) {
                break;
            }
            kept.add(0, rendered);
            used += tokens;
            if (kept.size() >= Math.max(4, properties.getRecentMessages())) {
                break;
            }
        }
        if (kept.isEmpty()) {
            return "";
        }
        return "## 最近对话（原文，按时间顺序）\n" + String.join("\n", kept);
    }

    private String renderMessage(ChatMessage message, int maxChars) {
        String content = message.content() == null ? "" : message.content();
        String compressed = Texts.headTail(content, Math.max(80, maxChars * 3 / 4),
                Math.max(40, maxChars / 4));
        return "[" + (message.role() == null ? MessageRole.USER : message.role()) + "] "
                + compressed.strip();
    }

    private String renderArtifacts(List<ArtifactRef> artifacts, int budget) {
        if (artifacts == null || artifacts.isEmpty()) {
            return "";
        }
        int maxItems = Math.max(1, properties.getArtifactMaxItems());
        int perItem = Math.max(80, budget / Math.min(artifacts.size(), maxItems));
        StringBuilder block = new StringBuilder(
                "## 本会话交付物（连续编辑基线；请在其基础上修改，不要从头重写）\n");
        for (int i = 0; i < artifacts.size(); i++) {
            ArtifactRef ref = artifacts.get(i);
            Artifact artifact = ref.artifact();
            if (i >= maxItems) {
                block.append("- 其他交付物：").append(artifact.name())
                        .append("（mime=").append(artifact.mimeType())
                        .append("，artifactId=").append(artifact.artifactId())
                        .append("，v").append(artifact.version()).append("）\n");
                continue;
            }
            StringBuilder item = new StringBuilder();
            item.append(i == 0 ? "### 上一版交付物：" : "### 交付物 " + (i + 1) + "：")
                    .append(artifact.name())
                    .append("（mime=").append(artifact.mimeType())
                    .append("，artifactId=").append(artifact.artifactId())
                    .append("，version=").append(artifact.version())
                    .append("）\n");
            String digest = ContextMedia.digest(artifact.name(), artifact.mimeType(), ref.content(),
                    properties.getArtifactOutlineLines());
            if (!digest.isBlank()) {
                item.append("结构摘要：\n").append(digest).append('\n');
            }
            if (!ref.content().isBlank()) {
                String excerpt = ContextMedia.excerpt(ref.content(), properties.getArtifactHeadChars(),
                        properties.getArtifactTailChars(), Math.max(60, perItem / 2));
                item.append("内容头尾摘录：\n").append(excerpt).append('\n');
            } else if (ContextMedia.isTextMime(artifact.mimeType())) {
                item.append("（内容较大或暂不可读，可通过 artifactId 使用产物读取工具获取全文）\n");
            } else {
                item.append("（非文本产物，可通过 artifactId 下载或预览）\n");
            }
            block.append(Texts.truncateToTokens(item.toString(), perItem)).append('\n');
        }
        return block.toString().strip();
    }

    private String renderAttachments(List<AttachmentRef> attachments, String goal, int budget) {
        if (attachments == null || attachments.isEmpty()) {
            return "";
        }
        int maxItems = Math.max(1, properties.getAttachmentMaxItems());
        int perItem = Math.max(80, budget / Math.min(attachments.size(), maxItems));
        StringBuilder block = new StringBuilder(
                "## 本会话附件（跨轮次保留；不要因为只看最近一轮而忽略它们）\n");
        for (int i = 0; i < attachments.size(); i++) {
            AttachmentRef ref = attachments.get(i);
            Attachment attachment = ref.attachment();
            if (i >= maxItems) {
                block.append("- 其他附件：").append(attachment.name())
                        .append("（kind=").append(attachment.kind())
                        .append("，attachmentId=").append(attachment.attachmentId()).append("）\n");
                continue;
            }
            StringBuilder item = new StringBuilder();
            item.append("### ").append(ref.current() ? "本轮上传：" : "此前轮次上传：")
                    .append(attachment.name())
                    .append("（mime=").append(attachment.mimeType())
                    .append("，kind=").append(attachment.kind())
                    .append("，attachmentId=").append(attachment.attachmentId()).append("）\n");
            String summary = Texts.truncate(attachment.summary(),
                    Math.max(80, properties.getAttachmentSummaryChars()));
            if (!summary.isBlank()) {
                item.append("摘要：").append(summary.strip()).append('\n');
            }
            if (ref.current() && goalContains(goal, attachment.text())) {
                item.append("（正文已完整包含在当前用户请求中，此处不再重复）\n");
            } else if (!attachment.text().isBlank()) {
                String excerpt = ContextMedia.excerpt(attachment.text(),
                        properties.getAttachmentHeadChars(), properties.getAttachmentTailChars(),
                        Math.max(60, perItem / 2));
                item.append("内容摘录：\n").append(excerpt).append('\n');
            }
            block.append(Texts.truncateToTokens(item.toString(), perItem)).append('\n');
        }
        return block.toString().strip();
    }

    private String renderMemory(List<AgentMemory> memories, int budget) {
        if (memories == null || memories.isEmpty()) {
            return "";
        }
        String rendered = MEMORY_RENDERER.render(memories);
        return Texts.truncateToTokens(rendered, budget);
    }

    private String renderSources(Map<String, Object> metadata, int budget) {
        Object raw = metadata.get("deepseekSources");
        if (!(raw instanceof List<?> list) || list.isEmpty()) {
            return "";
        }
        StringBuilder block = new StringBuilder("## 实时搜索结果（本次请求）\n");
        for (Object entry : list) {
            if (!(entry instanceof Map<?, ?> map)) {
                continue;
            }
            block.append("- ").append(string(map.get("title")))
                    .append(" | ").append(string(map.get("url")))
                    .append('\n');
            String snippet = string(map.get("snippet"));
            if (!snippet.isBlank()) {
                block.append("  ").append(Texts.oneLine(snippet, 60)).append('\n');
            }
        }
        return Texts.truncateToTokens(block.toString().strip(), budget);
    }

    private void fitToBudget(List<Section> sections, int budget) {
        List<String> trimOrder = List.of("source", "memory", "attachment", "artifact", "recent");
        int guard = 0;
        while (Texts.estimateTokens(join(sections)) > budget && guard++ < 12) {
            boolean trimmed = false;
            for (String name : trimOrder) {
                Section section = find(sections, name);
                if (section == null || section.text().isBlank()) {
                    continue;
                }
                int tokens = Texts.estimateTokens(section.text());
                if (tokens <= Math.max(32, properties.getMinSectionTokens())) {
                    continue;
                }
                section.text(Texts.truncateToTokens(section.text(), Math.max(32, tokens / 2)));
                trimmed = true;
                break;
            }
            if (!trimmed) {
                break;
            }
        }
        if (Texts.estimateTokens(join(sections)) > budget) {
            // Last resort: drop the lowest priority optional sections entirely. Summary and the
            // current request are never dropped.
            for (String name : trimOrder) {
                Section section = find(sections, name);
                if (section != null) {
                    section.text("");
                }
                if (Texts.estimateTokens(join(sections)) <= budget) {
                    break;
                }
            }
        }
    }

    private static Section find(List<Section> sections, String name) {
        for (Section section : sections) {
            if (section.name().equals(name)) {
                return section;
            }
        }
        return null;
    }

    private static String join(List<Section> sections) {
        List<String> parts = new ArrayList<>();
        for (Section section : sections) {
            if (!section.text().isBlank()) {
                parts.add(section.text());
            }
        }
        return String.join("\n\n", parts);
    }

    private int sectionBudget(double share) {
        int budget = Math.max(600, properties.getMaxTokens()) - PROMPT_OVERHEAD_TOKENS;
        return share(Math.max(400, budget), share);
    }

    private int share(int effective, double ratio) {
        double value = ratio <= 0 ? 0 : ratio;
        return Math.max(properties.getMinSectionTokens(),
                (int) Math.round(effective * value));
    }

    /**
     * Query expansion: current request + rolling summary + the last two user turns. A bare
     * "继续/接着改" follow-up would otherwise recall almost nothing from long term memory.
     */
    private String recallQuery(AgentTask task, AgentExecutionContext base,
            ConversationSummary summary, List<ChatMessage> recent) {
        StringBuilder query = new StringBuilder();
        String prompt = string(base.metadata().get("originalPrompt"));
        if (Texts.isBlank(prompt)) {
            prompt = base.goal();
        }
        query.append(Texts.truncate(prompt, 2000));
        if (summary != null && !Texts.isBlank(summary.summary())) {
            query.append("\n").append(Texts.truncate(summary.summary(), 800));
        }
        if (recent != null) {
            int taken = 0;
            for (int i = recent.size() - 1; i >= 0 && taken < 2; i--) {
                ChatMessage message = recent.get(i);
                if (message.role() == MessageRole.USER && !Texts.isBlank(message.content())) {
                    query.append("\n").append(Texts.truncate(message.content(), 500));
                    taken++;
                }
            }
        }
        return Texts.truncate(query.toString(), 3200);
    }

    private static boolean goalContains(String goal, String text) {
        if (Texts.isBlank(goal) || Texts.isBlank(text)) {
            return false;
        }
        String probe = text.strip();
        probe = probe.length() > 160 ? probe.substring(0, 160) : probe;
        return goal.contains(probe);
    }

    private static String firstNonBlank(String... values) {
        for (String value : values) {
            if (!Texts.isBlank(value)) {
                return value;
            }
        }
        return null;
    }

    private static String string(Object value) {
        return value == null ? "" : String.valueOf(value);
    }

    private static List<String> stringList(Object value) {
        if (!(value instanceof List<?> list)) {
            return List.of();
        }
        List<String> result = new ArrayList<>();
        for (Object entry : list) {
            if (entry != null && !String.valueOf(entry).isBlank()) {
                result.add(String.valueOf(entry));
            }
        }
        return result;
    }

    private record ArtifactRef(Artifact artifact, String content) {
    }

    private record AttachmentRef(Attachment attachment, boolean current) {
    }

    private static final class Section {
        private final String name;
        private String text;

        private Section(String name, String text) {
            this.name = name;
            this.text = text == null ? "" : text;
        }

        private String name() {
            return name;
        }

        private String text() {
            return text;
        }

        private void text(String value) {
            this.text = value == null ? "" : value;
        }
    }
}
