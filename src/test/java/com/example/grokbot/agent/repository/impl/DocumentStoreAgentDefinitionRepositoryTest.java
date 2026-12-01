package com.example.grokbot.agent.repository.impl;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.example.grokbot.agent.domain.AgentDefinition;
import com.example.grokbot.infrastructure.persistence.InMemoryDocumentStore;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class DocumentStoreAgentDefinitionRepositoryTest {

    private final DocumentStoreAgentDefinitionRepository repository =
            new DocumentStoreAgentDefinitionRepository(new InMemoryDocumentStore());

    @Test
    void savesAndReadsBackDefinition() {
        AgentDefinition definition = definition("user-1", "agent-1");
        repository.save(definition).block(Duration.ofSeconds(5));

        AgentDefinition loaded = repository.findById("user-1", "agent-1")
                .block(Duration.ofSeconds(5));

        assertEquals("agent-1", loaded.agentId());
        assertEquals("Research Bot", loaded.name());
    }

    @Test
    void findByIdIsTenantScoped() {
        repository.save(definition("user-1", "agent-1")).block(Duration.ofSeconds(5));

        assertTrue(repository.findById("user-2", "agent-1").blockOptional(Duration.ofSeconds(5))
                .isEmpty());
    }

    @Test
    void findByBotIsTenantScoped() {
        repository.save(definition("user-1", "agent-1")).block(Duration.ofSeconds(5));
        repository.save(definition("user-1", "agent-2")).block(Duration.ofSeconds(5));
        repository.save(definition("user-2", "agent-3")).block(Duration.ofSeconds(5));

        List<AgentDefinition> byBot = repository.findByBot("user-1", "bot-1")
                .collectList().block(Duration.ofSeconds(5));

        assertEquals(2, byBot.size());
    }

    @Test
    void blankSelectorsReturnNothing() {
        assertTrue(repository.findById(null, "agent-1").blockOptional(Duration.ofSeconds(5))
                .isEmpty());
        assertEquals(0, repository.findByBot("user-1", null).collectList()
                .block(Duration.ofSeconds(5)).size());
    }

    private static AgentDefinition definition(String userId, String agentId) {
        Instant now = Instant.now();
        return new AgentDefinition(agentId, userId, "bot-1", "Research Bot", "researcher",
                "prompt", List.of(), List.of(), "model", Map.of(), now, now);
    }
}
