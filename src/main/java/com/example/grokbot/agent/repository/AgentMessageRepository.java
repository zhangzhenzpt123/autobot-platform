package com.example.grokbot.agent.repository;

import com.example.grokbot.agent.domain.AgentMessage;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

/** Persistence port of the agent collaboration protocol. */
public interface AgentMessageRepository {

    Mono<AgentMessage> append(AgentMessage message);

    Flux<AgentMessage> findByTask(String taskId);

    Flux<AgentMessage> findByConversation(String conversationId, int limit);
}
