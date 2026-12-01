package com.example.grokbot.chat.repository;

import com.example.grokbot.chat.domain.Conversation;
import com.example.grokbot.common.persistence.Collections;
import com.example.grokbot.infrastructure.persistence.DocumentStore;
import java.util.Map;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

/** DocumentStore backed conversation repository. */
@Component
public class ConversationRepositoryAdapter implements ConversationRepository {

    private final DocumentStore documents;

    public ConversationRepositoryAdapter(DocumentStore documents) {
        this.documents = documents;
    }

    @Override
    public Mono<Conversation> save(Conversation conversation) {
        return documents.save(Collections.BOT_CHATS, conversation.conversationId(), conversation);
    }

    @Override
    public Mono<Conversation> findById(String userId, String conversationId) {
        return documents.findById(Collections.BOT_CHATS, conversationId, Conversation.class)
                .filter(java.util.Optional::isPresent)
                .map(java.util.Optional::get)
                .filter(conversation -> conversation.userId().equals(userId));
    }

    @Override
    public Flux<Conversation> findByBot(String userId, String botId, int limit, int offset) {
        return documents.find(Collections.BOT_CHATS, Map.of("userId", userId, "botId", botId),
                Map.of("updatedAt", -1), limit, offset, Conversation.class);
    }

    @Override
    public Flux<Conversation> findByUser(String userId, int limit, int offset) {
        return documents.find(Collections.BOT_CHATS, Map.of("userId", userId),
                Map.of("updatedAt", -1), limit, offset, Conversation.class);
    }
}
