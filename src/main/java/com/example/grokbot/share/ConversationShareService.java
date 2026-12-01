package com.example.grokbot.share;

import com.example.grokbot.chat.ChatService;
import com.example.grokbot.chat.domain.ChatMessage;
import com.example.grokbot.chat.domain.Conversation;
import com.example.grokbot.common.persistence.Collections;
import com.example.grokbot.common.util.Ids;
import com.example.grokbot.common.util.Texts;
import com.example.grokbot.infrastructure.config.AutoBotProperties;
import com.example.grokbot.infrastructure.persistence.DocumentStore;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;

/**
 * Read-only conversation sharing: mints a token URL and renders a lightweight, escaped HTML page
 * with the full message history. No API/auth is required for the public page; the token is the
 * capability.
 */
@Service
public class ConversationShareService {

    private static final DateTimeFormatter TIME =
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm 'UTC'").withZone(ZoneOffset.UTC);

    private final DocumentStore documents;
    private final ChatService chats;
    private final AutoBotProperties properties;
    private final Clock clock;

    public ConversationShareService(DocumentStore documents, ChatService chats,
            AutoBotProperties properties, Clock clock) {
        this.documents = documents;
        this.chats = chats;
        this.properties = properties;
        this.clock = clock;
    }

    public Mono<ConversationShare> share(String userId, String conversationId) {
        return chats.getConversation(userId, conversationId)
                .flatMap(conversation -> {
                    String token = Ids.newId("cshare");
                    String url = baseUrl(properties.getArtifact().getPublicBaseUrl())
                            + "/share/chat/" + token;
                    ConversationShare share = new ConversationShare(token, conversationId, userId,
                            url, Instant.now(clock));
                    return documents.save(Collections.CONVERSATION_SHARES, token, share);
                })
                .subscribeOn(Schedulers.boundedElastic());
    }

    public Flux<ConversationShare> list(String userId, String conversationId) {
        return documents.find(Collections.CONVERSATION_SHARES,
                Map.of("userId", userId, "conversationId", conversationId),
                Map.of("createdAt", -1), 50, 0, ConversationShare.class);
    }

    public Mono<ConversationShare> find(String token) {
        return documents.findById(Collections.CONVERSATION_SHARES, token, ConversationShare.class)
                .flatMap(optional -> optional.map(Mono::just).orElseGet(Mono::empty));
    }

    public Mono<Void> revoke(String userId, String conversationId, String token) {
        return documents.delete(Collections.CONVERSATION_SHARES,
                        Map.of("token", token, "userId", userId,
                                "conversationId", conversationId))
                .then();
    }

    /** Renders the public HTML page. Message content is escaped; no scripts are emitted. */
    public Mono<String> renderHtml(String token) {
        return find(token)
                .flatMap(share -> chats.getConversation(share.userId(), share.conversationId())
                        .flatMap(conversation -> chats.listMessages(share.userId(),
                                        share.conversationId(), 200, 0)
                                .map(messages -> page(conversation, share, messages))));
    }

    private String page(Conversation conversation, ConversationShare share,
            List<ChatMessage> messages) {
        String title = Texts.isBlank(conversation.title()) ? "会话记录" : conversation.title();
        StringBuilder body = new StringBuilder();
        for (ChatMessage message : messages) {
            boolean user = message.role() != null
                    && "USER".equalsIgnoreCase(message.role().name());
            body.append("<article class=\"msg ").append(user ? "user" : "assistant").append("\">")
                    .append("<div class=\"who\">").append(user ? "用户" : "AutoBot")
                    .append(" · ").append(message.createdAt() == null ? ""
                            : esc(TIME.format(message.createdAt())))
                    .append("</div><pre>").append(esc(message.content())).append("</pre></article>");
        }
        return "<!doctype html><html lang=\"zh-CN\"><head><meta charset=\"utf-8\">"
                + "<meta name=\"viewport\" content=\"width=device-width, initial-scale=1\">"
                + "<title>" + esc(title) + " · AutoBot</title><style>"
                + "*{box-sizing:border-box}body{margin:0;background:#f8fafc;color:#1f2329;"
                + "font-family:-apple-system,BlinkMacSystemFont,'PingFang SC',sans-serif}"
                + "main{max-width:780px;margin:0 auto;padding:40px 20px 60px}"
                + "header{margin-bottom:26px}.badge{display:inline-flex;align-items:center;"
                + "justify-content:center;width:34px;height:34px;border-radius:10px;"
                + "background:#4d6bfe;color:#fff;font-size:12px;font-weight:700}"
                + "h1{font-size:24px;margin:12px 0 6px}header p{color:#8a90a0;margin:0;font-size:13px}"
                + ".msg{margin:20px 0;padding:14px 16px;background:#fff;border:1px solid #eceef4;"
                + "border-radius:16px}.msg.user{background:#eef2ff;border-color:#dfe6ff;"
                + "margin-left:auto;max-width:86%}.msg.assistant{background:#fff;max-width:100%}"
                + ".who{font-size:11px;color:#8a90a0;margin-bottom:8px}"
                + "pre{margin:0;white-space:pre-wrap;word-break:break-word;font-family:inherit;"
                + "font-size:14px;line-height:1.75}"
                + "footer{margin-top:32px;color:#a0a6b3;font-size:11px;text-align:center}"
                + "</style></head><body><main><header><div class=\"badge\">AB</div>"
                + "<h1>" + esc(title) + "</h1><p>共享会话 · "
                + esc(TIME.format(share.createdAt())) + " · 只读</p></header><section>"
                + body + "</section><footer>Generated by AutoBot</footer></main></body></html>";
    }

    private static String esc(String value) {
        if (value == null) {
            return "";
        }
        return value.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
                .replace("\"", "&quot;").replace("'", "&#39;");
    }

    private static String baseUrl(String value) {
        String base = Texts.isBlank(value) ? "http://localhost:8080" : value.strip();
        return base.endsWith("/") ? base.substring(0, base.length() - 1) : base;
    }
}
