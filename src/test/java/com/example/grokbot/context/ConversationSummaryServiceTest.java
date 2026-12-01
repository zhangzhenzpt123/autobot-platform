package com.example.grokbot.context;

import static org.assertj.core.api.Assertions.assertThat;

import com.example.grokbot.chat.domain.ChatMessage;
import com.example.grokbot.chat.repository.ChatMessageRepositoryAdapter;
import com.example.grokbot.common.enums.MessageRole;
import com.example.grokbot.infrastructure.persistence.InMemoryDocumentStore;
import com.example.grokbot.tool.TestProviders;
import java.time.Instant;
import java.util.Map;
import org.junit.jupiter.api.Test;
import reactor.test.StepVerifier;

/** Rolling summary: only older turns are compressed, raw messages stay untouched. */
class ConversationSummaryServiceTest {

    private static final String USER = "user-1";
    private static final String BOT = "bot-1";
    private static final String CONV = "conv-1";

    private final InMemoryDocumentStore store = new InMemoryDocumentStore();
    private final ChatMessageRepositoryAdapter messages = new ChatMessageRepositoryAdapter(store);
    private final DocumentConversationSummaryRepository summaries =
            new DocumentConversationSummaryRepository(store);
    private final ContextBudgetProperties properties = new ContextBudgetProperties();
    private final DefaultConversationSummaryService service = new DefaultConversationSummaryService(
            messages, summaries, TestProviders.empty(), properties);

    @Test
    void compressesOldTurnsAndPinsHardConstraints() {
        Instant base = Instant.parse("2026-01-01T00:00:00Z");
        for (int i = 0; i < 30; i++) {
            MessageRole role = i % 2 == 0 ? MessageRole.USER : MessageRole.ASSISTANT;
            String content = i % 2 == 0
                    ? "第 " + i + " 轮：周报必须使用中文，并保留 FAQ 章节。"
                    : "已完成第 " + i + " 轮，下一步补充图表。";
            messages.append(new ChatMessage("m" + i, CONV, USER, BOT, null, role, content, Map.of(),
                    base.plusSeconds(i * 60L))).block();
        }

        StepVerifier.create(service.refresh(USER, BOT, CONV))
                .assertNext(summary -> {
                    assertThat(summary.conversationId()).isEqualTo(CONV);
                    assertThat(summary.messageCount()).isEqualTo(30);
                    assertThat(summary.summary()).contains("会话目标");
                    assertThat(summary.pinnedFacts()).isNotEmpty();
                    assertThat(summary.pinnedFacts())
                            .anyMatch(fact -> fact.contains("必须使用中文"));
                    assertThat(summary.openItems())
                            .anyMatch(item -> item.contains("下一步补充图表"));
                    // Only the newest keepRecent window (m22..m29) stays verbatim; the summary
                    // deliberately covers the older part.
                    assertThat(summary.lastMessageId()).isEqualTo("m21");
                    assertThat(summary.to()).isEqualTo(base.plusSeconds(21 * 60L));
                })
                .verifyComplete();

        StepVerifier.create(service.latest(USER, BOT, CONV))
                .assertNext(latest -> assertThat(latest.messageCount()).isEqualTo(30))
                .verifyComplete();
    }

    @Test
    void shortConversationHasNoSummaryYet() {
        Instant now = Instant.now();
        messages.append(new ChatMessage("m0", CONV, USER, BOT, null, MessageRole.USER,
                "帮我写周报", Map.of(), now)).block();
        messages.append(new ChatMessage("m1", CONV, USER, BOT, null, MessageRole.ASSISTANT,
                "好的，请提供数据", Map.of(), now.plusSeconds(1))).block();

        StepVerifier.create(service.refresh(USER, BOT, CONV)).verifyComplete();
    }
}
