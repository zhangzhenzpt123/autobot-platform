package com.example.grokbot.agent.collaboration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.example.grokbot.agent.domain.AgentMessage;
import com.example.grokbot.agent.domain.AgentMessageType;
import com.example.grokbot.agent.repository.AgentMessageRepository;
import com.example.grokbot.infrastructure.persistence.InMemoryDocumentStore;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class AgentMessagingServiceTest {

    private AgentMessagingService messaging;

    @BeforeEach
    void setUp() {
        AgentMessageRepository repository = new DocumentStoreAgentMessageRepository(
                new InMemoryDocumentStore());
        messaging = new DefaultAgentMessagingService(repository);
    }

    @Test
    void delegationResultAndStatusArePersistedAsTaskMailbox() {
        messaging.delegate("conv-1", "brain", "worker-1", "task-7", "research topic",
                Map.of("parentTaskId", "task-1")).block(Duration.ofSeconds(5));
        messaging.result("conv-1", "worker-1", "brain", "task-7", "the topic is X",
                Map.of("tokens", 42)).block(Duration.ofSeconds(5));
        messaging.status("conv-1", "worker-1", "brain", "task-7", "SUCCEEDED", null)
                .block(Duration.ofSeconds(5));

        List<AgentMessage> mailbox = messaging.mailbox("task-7").collectList()
                .block(Duration.ofSeconds(5));

        assertEquals(3, mailbox.size());
        assertEquals(AgentMessageType.TASK_DELEGATION.name(), mailbox.get(0).messageType());
        assertEquals("research topic", mailbox.get(0).content());
        assertEquals(AgentMessageType.TASK_RESULT.name(), mailbox.get(1).messageType());
        assertEquals(AgentMessageType.TASK_STATUS.name(), mailbox.get(2).messageType());
        assertEquals("SUCCEEDED", mailbox.get(2).metadata().get("status"));
        assertTrue(mailbox.get(0).messageId().startsWith("msg_"));
    }

    @Test
    void conversationMailboxIsBoundedAndOrdered() {
        for (int i = 0; i < 5; i++) {
            messaging.inform("conv-2", "brain", "worker-1", "task-" + i, "message " + i, Map.of())
                    .block(Duration.ofSeconds(5));
        }

        List<AgentMessage> messages = messaging.conversationMailbox("conv-2", 3)
                .collectList().block(Duration.ofSeconds(5));

        assertEquals(3, messages.size());
        for (AgentMessage message : messages) {
            assertEquals("conv-2", message.conversationId());
        }
    }

    @Test
    void mailboxIsTenantNeutralButScopedByTask() {
        messaging.inform("conv-1", "agent-a", "agent-b", "task-a", "for a", Map.of())
                .block(Duration.ofSeconds(5));
        messaging.inform("conv-1", "agent-a", "agent-b", "task-b", "for b", Map.of())
                .block(Duration.ofSeconds(5));

        assertEquals(1, messaging.mailbox("task-a").collectList().block(Duration.ofSeconds(5))
                .size());
        assertEquals(0, messaging.mailbox("missing").collectList().block(Duration.ofSeconds(5))
                .size());
    }
}
