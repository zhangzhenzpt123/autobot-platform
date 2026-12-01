package com.example.grokbot.skill;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.example.grokbot.common.error.InvalidRequestException;
import com.example.grokbot.infrastructure.persistence.InMemoryDocumentStore;
import com.example.grokbot.skill.domain.SkillDefinition;
import com.example.grokbot.skill.executor.PromptSkillExecutor;
import com.example.grokbot.skill.registry.DefaultSkillRegistry;
import com.example.grokbot.skill.repository.DocumentSkillRepository;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import reactor.core.publisher.Flux;
import reactor.test.StepVerifier;

class PromptSkillExecutorTest {

    private DefaultSkillRegistry registry;
    private PromptSkillExecutor executor;

    @BeforeEach
    void setUp() {
        DocumentSkillRepository repository = new DocumentSkillRepository(new InMemoryDocumentStore());
        SkillLoader emptyLoader = () -> Flux.empty();
        registry = new DefaultSkillRegistry(emptyLoader, repository);
        executor = new PromptSkillExecutor(registry);
        Instant now = Instant.now();
        SkillDefinition skill = new SkillDefinition("account-health", "Account Health", "Analyze accounts",
                "1.0.0", "Analyze account {{account}} for week {{week}}.", List.of("crm.query"),
                Map.of("type", "object",
                        "properties", Map.of(
                                "account", Map.of("type", "string"),
                                "week", Map.of("type", "string")),
                        "required", List.of("account", "week")),
                Map.of(), Map.of("external_actions", "require_approval"), "test", true, now, now);
        StepVerifier.create(registry.register(skill)).verifyComplete();
    }

    @Test
    void validatesRequiredInputs() {
        StepVerifier.create(executor.execute(new SkillExecutor.SkillExecutionCommand("user-1", "bot-1",
                        "account-health", "task-1", Map.of("account", "acme"))))
                .expectError(InvalidRequestException.class)
                .verify();
    }

    @Test
    void unknownSkillIsReported() {
        StepVerifier.create(executor.execute(new SkillExecutor.SkillExecutionCommand("user-1", "bot-1",
                        "missing-skill", null, Map.of())))
                .expectError()
                .verify();
    }

    @Test
    void rendersInstructionsAndGoal() {
        StepVerifier.create(executor.execute(new SkillExecutor.SkillExecutionCommand("user-1", "bot-1",
                        "account-health", "task-1", Map.of("account", "acme", "week", "2026-W45"))))
                .assertNext(result -> {
                    assertEquals("account-health", result.skill().skillId());
                    assertTrue(result.renderedInstructions().contains("acme"));
                    assertTrue(result.renderedInstructions().contains("2026-W45"));
                    assertTrue(result.goal().contains("Execute skill"));
                    assertTrue(result.goal().contains("## Instructions"));
                    assertTrue(result.goal().contains("## Inputs"));
                    assertTrue(result.goal().contains("crm.query"));
                    assertEquals("acme", result.validatedInput().get("account"));
                })
                .verifyComplete();
    }
}
