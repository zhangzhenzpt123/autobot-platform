package com.example.grokbot.chat.repository;

import com.example.grokbot.chat.domain.ChatMessage;
import com.example.grokbot.common.persistence.Collections;
import com.example.grokbot.infrastructure.persistence.DocumentStore;
import java.util.Map;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

/** DocumentStore backed chat message repository. */
@Component
public class ChatMessageRepositoryAdapter implements ChatMessageRepository {

    private final DocumentStore documents;

    public ChatMessageRepositoryAdapter(DocumentStore documents) {
        this.documents = documents;
    }

    @Override
    public Mono<ChatMessage> append(ChatMessage message) {
        return documents.save(Collections.CHAT_MESSAGES, message.messageId(), message);
    }

    @Override
    public Flux<ChatMessage> findRecent(String conversationId, int limit) {
        return documents.find(Collections.CHAT_MESSAGES, Map.of("conversationId", conversationId),
                Map.of("createdAt", -1), limit, 0, ChatMessage.class)
                .collectList()
                .flatMapMany(list -> {
                    java.util.Collections.reverse(list);
                    return Flux.fromIterable(list);
                });
    }

    @Override
    public Flux<ChatMessage> findPage(String conversationId, int limit, int offset) {
        return documents.find(Collections.CHAT_MESSAGES, Map.of("conversationId", conversationId),
                Map.of("createdAt", 1), limit, offset, ChatMessage.class);
    }

    @Override
    public Mono<Boolean> existsAssistantForTask(String taskId) {
        return documents.exists(Collections.CHAT_MESSAGES,
                Map.of("taskId", taskId, "role", "ASSISTANT"));
    }

    @Override
    public Mono<Long> countByConversation(String conversationId) {
        return documents.count(Collections.CHAT_MESSAGES, Map.of("conversationId", conversationId));
    }
}
