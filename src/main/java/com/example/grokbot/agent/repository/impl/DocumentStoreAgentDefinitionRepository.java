package com.example.grokbot.agent.repository.impl;

import com.example.grokbot.agent.domain.AgentDefinition;
import com.example.grokbot.agent.repository.AgentDefinitionRepository;
import com.example.grokbot.infrastructure.persistence.DocumentStore;
import java.util.Map;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

/**
 * {@link AgentDefinitionRepository} adapter on top of the shared {@link DocumentStore}. Every query
 * is tenant scoped by {@code userId}.
 */
@Component
public class DocumentStoreAgentDefinitionRepository implements AgentDefinitionRepository {

    /** Collection name owned by the agent runtime module. */
    public static final String COLLECTION = "agent_definitions";

    private final DocumentStore documentStore;

    public DocumentStoreAgentDefinitionRepository(DocumentStore documentStore) {
        this.documentStore = documentStore;
    }

    @Override
    public Mono<AgentDefinition> save(AgentDefinition definition) {
        return documentStore.save(COLLECTION, definition.agentId(), definition);
    }

    @Override
    public Mono<AgentDefinition> findById(String userId, String agentId) {
        if (userId == null || agentId == null) {
            return Mono.empty();
        }
        return documentStore.find(COLLECTION, Map.of("_id", agentId, "userId", userId), null, 1, 0,
                AgentDefinition.class).next();
    }

    @Override
    public Flux<AgentDefinition> findByBot(String userId, String botId) {
        if (userId == null || botId == null) {
            return Flux.empty();
        }
        return documentStore.find(COLLECTION, Map.of("userId", userId, "botId", botId),
                Map.of("createdAt", 1), 100, 0, AgentDefinition.class);
    }
}
