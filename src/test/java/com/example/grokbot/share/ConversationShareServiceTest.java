package com.example.grokbot.share;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.example.grokbot.chat.ChatService;
import com.example.grokbot.chat.domain.ChatMessage;
import com.example.grokbot.chat.domain.Conversation;
import com.example.grokbot.chat.domain.ConversationType;
import com.example.grokbot.common.enums.MessageRole;
import com.example.grokbot.infrastructure.config.AutoBotProperties;
import com.example.grokbot.infrastructure.persistence.InMemoryDocumentStore;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import reactor.core.publisher.Mono;

class ConversationShareServiceTest {

    private ChatService chats;
    private ConversationShareService service;

    @BeforeEach
    void setUp() {
        chats = mock(ChatService.class);
        AutoBotProperties properties = new AutoBotProperties();
        properties.getArtifact().setPublicBaseUrl("http://example.test");
        service = new ConversationShareService(new InMemoryDocumentStore(), chats, properties,
                Clock.systemUTC());

        Conversation conversation = new Conversation("c1", "u1", "bot1", "季度复盘",
                ConversationType.DIRECT, List.of(), Map.of(), Instant.now(), Instant.now());
        when(chats.getConversation("u1", "c1")).thenReturn(Mono.just(conversation));
        when(chats.listMessages("u1", "c1", 200, 0)).thenReturn(Mono.just(List.of(
                new ChatMessage("m1", "c1", "u1", "bot1", null, MessageRole.USER,
                        "请总结本期数据", Map.of(), Instant.now()),
                new ChatMessage("m2", "c1", "u1", "bot1", null, MessageRole.ASSISTANT,
                        "# 结论\n<script>alert(1)</script>", Map.of(), Instant.now()))));
    }

    @Test
    void createsTokenUrlAndRendersEscapedHtml() {
        ConversationShare share = service.share("u1", "c1").block();
        assertThat(share).isNotNull();
        assertThat(share.url()).startsWith("http://example.test/share/chat/");
        assertThat(service.find(share.token()).block()).isEqualTo(share);

        String html = service.renderHtml(share.token()).block();
        assertThat(html).contains("季度复盘").contains("请总结本期数据")
                .contains("&lt;script&gt;").doesNotContain("<script>alert(1)</script>");
    }

    @Test
    void listsAndRevokesShares() {
        ConversationShare share = service.share("u1", "c1").block();
        assertThat(service.list("u1", "c1").collectList().block()).hasSize(1);

        service.revoke("u1", "c1", share.token()).block();
        assertThat(service.list("u1", "c1").collectList().block()).isEmpty();
    }
}
