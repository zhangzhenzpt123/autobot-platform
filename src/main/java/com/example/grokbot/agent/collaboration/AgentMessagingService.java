package com.example.grokbot.agent.collaboration;

import com.example.grokbot.agent.domain.AgentMessage;
import java.util.Map;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

/**
 * Conversation scoped mailbox of the agent collaboration protocol. Agents never call each other
 * through in-memory objects: delegation, results and status are persisted messages.
 */
public interface AgentMessagingService {

    /** Persist an already assembled message. */
    Mono<AgentMessage> send(AgentMessage message);

    /** Record a delegation from a parent agent to a worker agent. */
    Mono<AgentMessage> delegate(String conversationId, String fromAgentId, String toAgentId,
            String taskId, String goal, Map<String, Object> metadata);

    /** Record the result of a delegated task. */
    Mono<AgentMessage> result(String conversationId, String fromAgentId, String toAgentId,
            String taskId, String result, Map<String, Object> metadata);

    /** Record a status transition message. */
    Mono<AgentMessage> status(String conversationId, String fromAgentId, String toAgentId,
            String taskId, String status, Map<String, Object> metadata);

    /** Record an informational message. */
    Mono<AgentMessage> inform(String conversationId, String fromAgentId, String toAgentId,
            String taskId, String content, Map<String, Object> metadata);

    /** Ordered mailbox of one task (oldest first). */
    Flux<AgentMessage> mailbox(String taskId);

    /** Latest messages of a conversation (oldest first, bounded). */
    Flux<AgentMessage> conversationMailbox(String conversationId, int limit);
}
