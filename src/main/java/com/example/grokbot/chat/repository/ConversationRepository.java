package com.example.grokbot.chat.repository;

import com.example.grokbot.chat.domain.Conversation;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

/** Tenant scoped persistence port for conversations. */
public interface ConversationRepository {

    Mono<Conversation> save(Conversation conversation);

    Mono<Conversation> findById(String userId, String conversationId);

    Flux<Conversation> findByBot(String userId, String botId, int limit, int offset);

    Flux<Conversation> findByUser(String userId, int limit, int offset);
}
