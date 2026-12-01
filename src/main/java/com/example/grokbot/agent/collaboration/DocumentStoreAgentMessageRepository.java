package com.example.grokbot.agent.collaboration;

import com.example.grokbot.agent.domain.AgentMessage;
import com.example.grokbot.agent.repository.AgentMessageRepository;
import com.example.grokbot.common.persistence.Collections;
import com.example.grokbot.infrastructure.persistence.DocumentStore;
import java.util.Map;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

/**
 * {@link AgentMessageRepository} adapter on top of the shared {@link DocumentStore}
 * ({@code agent_messages} collection). Task and conversation queries are ordered by creation time.
 */
@Component
public class DocumentStoreAgentMessageRepository implements AgentMessageRepository {

    private static final int MAX_PAGE = 500;

    private final DocumentStore documentStore;

    public DocumentStoreAgentMessageRepository(DocumentStore documentStore) {
        this.documentStore = documentStore;
    }

    @Override
    public Mono<AgentMessage> append(AgentMessage message) {
        return documentStore.save(Collections.AGENT_MESSAGES, message.messageId(), message);
    }

    @Override
    public Flux<AgentMessage> findByTask(String taskId) {
        if (taskId == null) {
            return Flux.empty();
        }
        return documentStore.find(Collections.AGENT_MESSAGES, Map.of("taskId", taskId),
                Map.of("createdAt", 1), MAX_PAGE, 0, AgentMessage.class);
    }

    @Override
    public Flux<AgentMessage> findByConversation(String conversationId, int limit) {
        if (conversationId == null) {
            return Flux.empty();
        }
        int pageSize = limit <= 0 ? 50 : Math.min(limit, MAX_PAGE);
        return documentStore.find(Collections.AGENT_MESSAGES,
                Map.of("conversationId", conversationId), Map.of("createdAt", 1), pageSize, 0,
                AgentMessage.class);
    }
}
