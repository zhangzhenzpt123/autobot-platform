package com.example.grokbot.context;

import com.example.grokbot.agent.runtime.LlmGateway;
import com.example.grokbot.chat.domain.ChatMessage;
import com.example.grokbot.chat.repository.ChatMessageRepository;
import com.example.grokbot.common.util.Ids;
import com.example.grokbot.common.util.JsonUtils;
import com.example.grokbot.common.util.Texts;
import com.fasterxml.jackson.databind.JsonNode;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;

/**
 * Default rolling summarizer. Every {@code grokbot.context.summary-refresh-every-messages} new
 * messages it folds the oldest part of the conversation into an updated summary while keeping the
 * recent window verbatim. When an LLM gateway is configured the summary is model generated;
 * otherwise (and on any model error) a deterministic extractive summary is stored, so the feature
 * is fully usable offline.
 */
@Service
public class DefaultConversationSummaryService implements ConversationSummaryService {

    private static final Logger log = LoggerFactory.getLogger(DefaultConversationSummaryService.class);
    private static final String SUMMARIZER_MARKER = "CONVERSATION_SUMMARIZER";

    private static final List<String> FACT_MARKERS = List.of(
            "必须", "不能", "不得", "不要", "请勿", "要求", "约束", "必须保留", "保留", "统一", "格式",
            "字数", "截止", "偏好", "喜欢", "以后", "始终", "默认",
            "must", "never", "always", "do not", "don't", "prefer", "requirement",
            "from now on", "keep", "constraint");
    private static final List<String> OPEN_MARKERS = List.of(
            "待", "下一步", "后续", "未完成", "需要确认", "还需要", "尚未", "todo", "next step",
            "follow up", "pending", "remaining");

    private final ChatMessageRepository messages;
    private final ConversationSummaryRepository summaries;
    private final ObjectProvider<LlmGateway> llmGateway;
    private final ContextBudgetProperties properties;

    public DefaultConversationSummaryService(ChatMessageRepository messages,
            ConversationSummaryRepository summaries, ObjectProvider<LlmGateway> llmGateway,
            ContextBudgetProperties properties) {
        this.messages = messages;
        this.summaries = summaries;
        this.llmGateway = llmGateway;
        this.properties = properties;
    }

    @Override
    public Mono<ConversationSummary> latest(String userId, String botId, String conversationId) {
        return summaries.findLatest(userId, botId, conversationId);
    }

    @Override
    public Mono<ConversationSummary> refresh(String userId, String botId, String conversationId) {
        return Mono.defer(() -> {
            if (Texts.isBlank(userId) || Texts.isBlank(conversationId)) {
                return Mono.empty();
            }
            Mono<Optional<ConversationSummary>> previous = summaries
                    .findLatest(userId, botId, conversationId)
                    .map(Optional::of)
                    .defaultIfEmpty(Optional.empty());
            return previous.flatMap(found -> messages.countByConversation(conversationId)
                    .flatMap(count -> refreshWith(userId, botId, conversationId, found.orElse(null),
                            count.intValue())));
        }).subscribeOn(Schedulers.boundedElastic());
    }

    @Override
    public void refreshAsync(String userId, String botId, String conversationId) {
        refresh(userId, botId, conversationId)
                .subscribeOn(Schedulers.boundedElastic())
                .subscribe(summary -> {
                }, error -> log.debug("Conversation summary refresh failed for {}: {}",
                        conversationId, error.toString()));
    }

    private Mono<ConversationSummary> refreshWith(String userId, String botId, String conversationId,
            ConversationSummary previous, int messageCount) {
        int every = Math.max(1, properties.getSummaryRefreshEveryMessages());
        if (previous != null && messageCount < previous.messageCount() + every) {
            return Mono.just(previous);
        }
        // Keep roughly a third of the recent window verbatim; the rest is folded into the
        // summary. The assembler additionally renders every message after summary.to verbatim.
        int keepRecent = Math.max(4, properties.getRecentMessages() / 3);
        int window = Math.max(previous == null ? keepRecent * 2 : keepRecent * 3,
                properties.getSummaryWindowMessages());
        return messages.findRecent(conversationId, window)
                .collectList()
                .flatMap(recent -> {
                    List<ChatMessage> candidates = new ArrayList<>();
                    Instant coveredTo = previous == null ? null : previous.to();
                    for (ChatMessage message : recent) {
                        if (Texts.isBlank(message.content())) {
                            continue;
                        }
                        if (coveredTo != null && message.createdAt() != null
                                && !message.createdAt().isAfter(coveredTo)) {
                            continue;
                        }
                        candidates.add(message);
                    }
                    // Keep the newest turns verbatim; only fold what falls out of the window.
                    int summarizeCount = candidates.size() - keepRecent;
                    if (summarizeCount <= 0) {
                        return Mono.justOrEmpty(previous);
                    }
                    List<ChatMessage> toSummarize = candidates.subList(0, summarizeCount);
                    if (toSummarize.isEmpty()) {
                        return Mono.justOrEmpty(previous);
                    }
                    return summarize(userId, botId, conversationId, previous, toSummarize, messageCount);
                });
    }

    private Mono<ConversationSummary> summarize(String userId, String botId, String conversationId,
            ConversationSummary previous, List<ChatMessage> folded, int messageCount) {
        Deterministic deterministic = deterministic(previous, folded);
        Mono<Deterministic> generated = llmSummary(previous, folded)
                .map(parsed -> merge(deterministic, parsed))
                .switchIfEmpty(Mono.fromSupplier(() -> deterministic))
                .onErrorResume(error -> {
                    log.debug("LLM conversation summary failed for {}: {}", conversationId,
                            error.toString());
                    return Mono.just(deterministic);
                });
        return generated.flatMap(result -> {
            Instant now = Instant.now();
            ChatMessage first = folded.get(0);
            ChatMessage last = folded.get(folded.size() - 1);
            ConversationSummary summary = new ConversationSummary(
                    Ids.newId("csum"),
                    userId,
                    botId,
                    conversationId,
                    Texts.headTail(result.summary(), Math.max(400, properties.getSummaryMaxChars() * 3 / 4),
                            Math.max(200, properties.getSummaryMaxChars() / 4)),
                    result.pinnedFacts(),
                    result.openItems(),
                    previous == null ? List.of() : previous.artifactIds(),
                    last.messageId(),
                    messageCount,
                    previous == null || previous.from() == null ? first.createdAt() : previous.from(),
                    last.createdAt() == null ? now : last.createdAt(),
                    previous == null || previous.createdAt() == null ? now : previous.createdAt(),
                    now);
            return summaries.save(summary);
        });
    }

    private Deterministic deterministic(ConversationSummary previous, List<ChatMessage> folded) {
        // Newly observed constraints come first: when a user changes a preference the latest
        // statement must survive the pinned-fact cap instead of an older one.
        Set<String> newFacts = new LinkedHashSet<>();
        Set<String> newOpen = new LinkedHashSet<>();
        List<String> goals = new ArrayList<>();
        List<String> progress = new ArrayList<>();

        for (ChatMessage message : folded) {
            String content = message.content() == null ? "" : message.content();
            if (message.role() == com.example.grokbot.common.enums.MessageRole.USER) {
                String goal = Texts.oneLine(content, 80);
                if (!goal.isBlank() && goals.size() < 6 && goals.stream().noneMatch(goal::equals)) {
                    goals.add(goal);
                }
                newFacts.addAll(extractSentences(content, FACT_MARKERS, 6));
                newOpen.addAll(extractSentences(content, OPEN_MARKERS, 4));
            } else {
                String line = Texts.oneLine(content, 120);
                if (!line.isBlank() && progress.size() < 4) {
                    progress.add(line);
                }
                newOpen.addAll(extractSentences(content, OPEN_MARKERS, 4));
            }
        }
        Set<String> facts = new LinkedHashSet<>(newFacts);
        if (previous != null) {
            facts.addAll(previous.pinnedFacts());
        }
        Set<String> open = new LinkedHashSet<>(newOpen);
        if (previous != null) {
            open.addAll(previous.openItems());
        }

        StringBuilder summary = new StringBuilder();
        if (previous != null && !previous.summary().isBlank()) {
            summary.append(previous.summary().strip()).append("\n\n");
        }
        summary.append("### 会话目标\n");
        if (goals.isEmpty()) {
            summary.append("- （无新增）\n");
        } else {
            goals.forEach(goal -> summary.append("- ").append(goal).append('\n'));
        }
        if (!progress.isEmpty()) {
            summary.append("### 最近进展\n");
            progress.forEach(line -> summary.append("- ").append(line).append('\n'));
        }
        List<String> factList = cap(facts, Math.max(4, properties.getPinnedFactsMax()));
        List<String> openList = cap(open, Math.max(4, properties.getPinnedFactsMax()));
        return new Deterministic(summary.toString().strip(), factList, openList);
    }

    private Mono<Deterministic> llmSummary(ConversationSummary previous, List<ChatMessage> folded) {
        LlmGateway gateway = llmGateway.getIfAvailable();
        if (gateway == null || !gateway.available()) {
            return Mono.empty();
        }
        StringBuilder transcript = new StringBuilder();
        if (previous != null && !previous.summary().isBlank()) {
            transcript.append("PREVIOUS_SUMMARY:\n").append(previous.summary()).append("\n\n");
        }
        transcript.append("NEW_MESSAGES:\n");
        for (ChatMessage message : folded) {
            transcript.append('[').append(message.role()).append("] ")
                    .append(Texts.truncate(message.content(), 1200)).append('\n');
        }
        LlmGateway.LlmRequest request = new LlmGateway.LlmRequest(systemPrompt(),
                transcript.toString(), List.of(), 0.1, 1200, Map.of("task", "conversation-summary"));
        return gateway.json(request)
                .timeout(properties.getSummaryLlmTimeout())
                .map(this::parse)
                .filter(parsed -> !parsed.summary().isBlank());
    }

    private Deterministic parse(String json) {
        if (Texts.isBlank(json)) {
            return new Deterministic("", List.of(), List.of());
        }
        try {
            JsonNode root = JsonUtils.read(json);
            String summary = root.path("summary").asText("");
            List<String> facts = strings(root.path("pinnedFacts"));
            List<String> open = strings(root.path("openItems"));
            return new Deterministic(Texts.truncate(summary.strip(), properties.getSummaryMaxChars()),
                    cap(facts, Math.max(4, properties.getPinnedFactsMax())),
                    cap(open, Math.max(4, properties.getPinnedFactsMax())));
        } catch (RuntimeException error) {
            log.debug("Invalid conversation summary JSON: {}", error.toString());
            return new Deterministic("", List.of(), List.of());
        }
    }

    private Deterministic merge(Deterministic fallback, Deterministic generated) {
        if (generated.summary().isBlank()) {
            return fallback;
        }
        Set<String> facts = new LinkedHashSet<>(generated.pinnedFacts());
        facts.addAll(fallback.pinnedFacts());
        Set<String> open = new LinkedHashSet<>(generated.openItems());
        open.addAll(fallback.openItems());
        return new Deterministic(generated.summary(),
                cap(facts, Math.max(4, properties.getPinnedFactsMax())),
                cap(open, Math.max(4, properties.getPinnedFactsMax())));
    }

    private List<String> extractSentences(String content, List<String> markers, int limit) {
        List<String> result = new ArrayList<>();
        for (String raw : content.split("[.!?。！？\\n]")) {
            String sentence = raw.strip();
            if (sentence.length() < 6 || sentence.length() > 240) {
                continue;
            }
            String lower = sentence.toLowerCase(Locale.ROOT);
            if (markers.stream().noneMatch(lower::contains)) {
                continue;
            }
            if (!result.contains(sentence)) {
                result.add(sentence);
            }
            if (result.size() >= limit) {
                break;
            }
        }
        return result;
    }

    private static List<String> cap(java.util.Collection<String> values, int max) {
        List<String> result = new ArrayList<>();
        for (String value : values) {
            if (result.size() >= max) {
                break;
            }
            if (value != null && !value.isBlank()) {
                result.add(value.strip());
            }
        }
        return List.copyOf(result);
    }

    private static List<String> strings(JsonNode node) {
        List<String> result = new ArrayList<>();
        if (node != null && node.isArray()) {
            for (JsonNode item : node) {
                if (item.isTextual() && !item.asText().isBlank()) {
                    result.add(item.asText().strip());
                }
            }
        }
        return result;
    }

    private String systemPrompt() {
        return SUMMARIZER_MARKER + "\n"
                + "You compress a long agent conversation into a rolling summary.\n"
                + "Return JSON only: {\"summary\":\"...\",\"pinnedFacts\":[\"...\"],"
                + "\"openItems\":[\"...\"]}\n"
                + "Rules: keep goals, confirmed facts, user preferences, hard constraints, decisions,"
                + " artifact names and unfinished work; drop small talk; never invent facts; write in"
                + " the user's language; summary <= 1200 chars; pinnedFacts are verbatim constraints"
                + " that must survive every later turn.";
    }

    private record Deterministic(String summary, List<String> pinnedFacts, List<String> openItems) {
    }
}
