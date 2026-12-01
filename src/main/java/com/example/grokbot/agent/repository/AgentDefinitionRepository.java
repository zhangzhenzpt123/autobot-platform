package com.example.grokbot.agent.repository;

import com.example.grokbot.agent.domain.AgentDefinition;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

/**
 * Persistence port for materialised agent definitions (added by the agent runtime module; the
 * shared contracts under {@code agent/domain} and the other repositories stay untouched).
 */
public interface AgentDefinitionRepository {

    Mono<AgentDefinition> save(AgentDefinition definition);

    Mono<AgentDefinition> findById(String userId, String agentId);

    Flux<AgentDefinition> findByBot(String userId, String botId);
}
