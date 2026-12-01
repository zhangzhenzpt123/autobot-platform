package com.example.grokbot.chat.repository;

import com.example.grokbot.chat.domain.ChatMessage;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

/** Append-only persistence port for chat messages. */
public interface ChatMessageRepository {

    Mono<ChatMessage> append(ChatMessage message);

    Flux<ChatMessage> findRecent(String conversationId, int limit);

    Flux<ChatMessage> findPage(String conversationId, int limit, int offset);

    Mono<Boolean> existsAssistantForTask(String taskId);

    Mono<Long> countByConversation(String conversationId);
}
