package com.example.grokbot.agent.factory;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.example.grokbot.agent.domain.AgentDefinition;
import com.example.grokbot.agent.domain.AgentTask;
import com.example.grokbot.agent.support.TestFixtures;
import com.example.grokbot.agent.support.TestFixtures.FakeAgentDefinitionRepository;
import com.example.grokbot.agent.support.TestFixtures.FakeBotRepository;
import com.example.grokbot.agent.support.TestFixtures.FakeSkillRegistry;
import com.example.grokbot.bot.domain.BotProfile;
import com.example.grokbot.common.enums.TaskStatus;
import java.time.Duration;
import java.util.Map;
import org.junit.jupiter.api.Test;

class DefaultAgentFactoryTest {

    private FakeAgentDefinitionRepository definitions() {
        return new FakeAgentDefinitionRepository();
    }

    private DefaultAgentFactory factory(FakeAgentDefinitionRepository definitions) {
        return new DefaultAgentFactory(TestFixtures.provider(new FakeBotRepository(TestFixtures.bot())),
                TestFixtures.provider(new FakeSkillRegistry()), TestFixtures.provider(definitions),
                TestFixtures.properties());
    }

    @Test
    void buildsDefinitionFromBotWithSkillsToolsAndFramework() {
        FakeAgentDefinitionRepository repository = definitions();
        DefaultAgentFactory factory = factory(repository);

        AgentDefinition definition = factory.forBot("user-1", "bot-1").block(Duration.ofSeconds(5));

        assertEquals("agent_bot-1", definition.agentId());
        assertEquals("bot-1", definition.botId());
        assertEquals("Research Bot", definition.name());
        assertTrue(definition.systemPrompt().contains("# Identity"));
        assertTrue(definition.systemPrompt().contains("Always cite sources."));
        assertTrue(definition.systemPrompt().contains("Skill skill-summary"));
        assertTrue(definition.systemPrompt().contains("fs.read"));
        assertEquals("spring-ai", definition.config().get("framework"));
        assertEquals("spring-ai", factory.resolveFramework(TestFixtures.bot()));
        assertTrue(repository.saved.containsKey("agent_bot-1"));
    }

    @Test
    void forTaskSpecialisesContextAndRole() {
        DefaultAgentFactory factory = factory(definitions());
        AgentTask task = TestFixtures.task("task-9", "task-1", TaskStatus.RUNNING, null);
        AgentTask withRole = new AgentTask(task.taskId(), task.parentTaskId(), task.userId(),
                task.botId(), task.agentId(), task.conversationId(), task.goal(), task.status(),
                task.priority(), Map.of("role", "reviewer"), task.resultSummary(), task.error(),
                task.attempts(), task.maxAttempts(), task.leaseOwner(), task.leaseExpiresAt(),
                task.idempotencyKey(), task.framework(), task.createdAt(), task.updatedAt(),
                task.startedAt(), task.finishedAt());

        AgentDefinition definition = factory.forTask(withRole).block(Duration.ofSeconds(5));

        assertEquals("reviewer", definition.role());
        assertEquals("task-9", definition.config().get("taskId"));
        assertEquals("task-1", definition.config().get("parentTaskId"));
    }

    @Test
    void forTaskToleratesRootTaskWithoutParent() {
        DefaultAgentFactory factory = factory(definitions());
        AgentTask rootTask = TestFixtures.task("task-root", null, TaskStatus.QUEUED, null);

        AgentDefinition definition = factory.forTask(rootTask).block(Duration.ofSeconds(5));

        assertEquals("task-root", definition.config().get("taskId"));
        assertFalse(definition.config().containsKey("parentTaskId"));
    }

    @Test
    void createWorkerBuildsEphemeralDefinition() {
        DefaultAgentFactory factory = factory(definitions());
        AgentDefinition parent = factory.forBot("user-1", "bot-1").block(Duration.ofSeconds(5));

        AgentDefinition worker = factory.createWorker(parent, "writer", "write the summary")
                .block(Duration.ofSeconds(5));

        assertEquals("worker-writer", worker.name());
        assertEquals("writer", worker.role());
        assertEquals(Boolean.TRUE, worker.config().get("worker"));
        assertEquals(Boolean.FALSE, worker.config().get("orchestrate"));
        assertEquals(parent.agentId(), worker.config().get("parentAgentId"));
        assertTrue(worker.systemPrompt().contains("write the summary"));
        assertTrue(worker.agentId().startsWith(parent.agentId() + ":worker:"));
    }

    @Test
    void unknownBotFallsBackToSyntheticProfile() {
        DefaultAgentFactory factory = new DefaultAgentFactory(
                TestFixtures.provider(new FakeBotRepository()), TestFixtures.provider(new FakeSkillRegistry()),
                TestFixtures.provider(definitions()), TestFixtures.properties());

        AgentDefinition definition = factory.forBot("user-1", "bot-x").block(Duration.ofSeconds(5));

        assertEquals("bot-x", definition.botId());
        assertFalse(definition.systemPrompt().isBlank());
    }

    @Test
    void resolveFrameworkFallsBackToGlobalConfiguration() {
        DefaultAgentFactory factory = factory(definitions());
        BotProfile withoutFramework = new BotProfile("bot-2", "user-1", "Bot", "role", "desc", "",
                "model", com.example.grokbot.common.enums.BotStatus.ACTIVE, java.util.List.of(),
                java.util.List.of(), Map.of(), java.time.Instant.now(), java.time.Instant.now());

        assertEquals("deterministic", factory.resolveFramework(withoutFramework));
    }
}
