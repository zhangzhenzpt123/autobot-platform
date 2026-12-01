package com.example.grokbot.agent.collaboration;

import com.example.grokbot.agent.domain.AgentMessage;
import com.example.grokbot.agent.domain.AgentMessageType;
import com.example.grokbot.agent.repository.AgentMessageRepository;
import com.example.grokbot.common.util.Ids;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

/**
 * Default mailbox implementation. Every message is persisted before it is visible, so a recovery
 * after a restart still sees the full collaboration history.
 */
@Component
public class DefaultAgentMessagingService implements AgentMessagingService {

    private final AgentMessageRepository repository;

    public DefaultAgentMessagingService(AgentMessageRepository repository) {
        this.repository = repository;
    }

    @Override
    public Mono<AgentMessage> send(AgentMessage message) {
        return repository.append(message);
    }

    @Override
    public Mono<AgentMessage> delegate(String conversationId, String fromAgentId, String toAgentId,
            String taskId, String goal, Map<String, Object> metadata) {
        return send(create(conversationId, fromAgentId, toAgentId, taskId,
                AgentMessageType.TASK_DELEGATION, goal, metadata));
    }

    @Override
    public Mono<AgentMessage> result(String conversationId, String fromAgentId, String toAgentId,
            String taskId, String result, Map<String, Object> metadata) {
        return send(create(conversationId, fromAgentId, toAgentId, taskId,
                AgentMessageType.TASK_RESULT, result, metadata));
    }

    @Override
    public Mono<AgentMessage> status(String conversationId, String fromAgentId, String toAgentId,
            String taskId, String status, Map<String, Object> metadata) {
        Map<String, Object> enriched = new LinkedHashMap<>();
        if (metadata != null) {
            enriched.putAll(metadata);
        }
        enriched.put("status", status);
        return send(create(conversationId, fromAgentId, toAgentId, taskId,
                AgentMessageType.TASK_STATUS, status, enriched));
    }

    @Override
    public Mono<AgentMessage> inform(String conversationId, String fromAgentId, String toAgentId,
            String taskId, String content, Map<String, Object> metadata) {
        return send(create(conversationId, fromAgentId, toAgentId, taskId,
                AgentMessageType.INFORM, content, metadata));
    }

    @Override
    public Flux<AgentMessage> mailbox(String taskId) {
        return repository.findByTask(taskId);
    }

    @Override
    public Flux<AgentMessage> conversationMailbox(String conversationId, int limit) {
        return repository.findByConversation(conversationId, limit);
    }

    private AgentMessage create(String conversationId, String fromAgentId, String toAgentId,
            String taskId, AgentMessageType type, String content, Map<String, Object> metadata) {
        return new AgentMessage(Ids.newId("msg"), conversationId, fromAgentId, toAgentId, taskId,
                type.name(), content == null ? "" : content,
                metadata == null ? Map.of() : new LinkedHashMap<>(metadata), Instant.now());
    }
}
