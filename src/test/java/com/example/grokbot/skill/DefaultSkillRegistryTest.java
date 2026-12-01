package com.example.grokbot.skill;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.example.grokbot.infrastructure.persistence.InMemoryDocumentStore;
import com.example.grokbot.skill.domain.SkillDefinition;
import com.example.grokbot.skill.registry.DefaultSkillRegistry;
import com.example.grokbot.skill.repository.DocumentSkillRepository;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import reactor.core.publisher.Flux;
import reactor.test.StepVerifier;

class DefaultSkillRegistryTest {

    @Test
    void reloadMergesLoaderAndPersistedDefinitions() {
        DocumentSkillRepository repository = new DocumentSkillRepository(new InMemoryDocumentStore());
        SkillDefinition loaded = skill("loaded-skill", "Loaded Skill");
        SkillDefinition persisted = skill("persisted-skill", "Persisted Skill");
        SkillLoader loader = () -> Flux.just(loaded);
        DefaultSkillRegistry registry = new DefaultSkillRegistry(loader, repository);

        StepVerifier.create(repository.save(persisted))
                .assertNext(saved -> assertEquals("persisted-skill", saved.skillId()))
                .verifyComplete();
        StepVerifier.create(registry.reload()).expectNext(2).verifyComplete();

        StepVerifier.create(registry.list().collectList())
                .assertNext(skills -> {
                    List<String> ids = skills.stream().map(SkillDefinition::skillId).toList();
                    assertTrue(ids.contains("loaded-skill"), ids.toString());
                    assertTrue(ids.contains("persisted-skill"), ids.toString());
                })
                .verifyComplete();
    }

    @Test
    void renderInstructionsIncludesSkillBodyAndTools() {
        DocumentSkillRepository repository = new DocumentSkillRepository(new InMemoryDocumentStore());
        SkillDefinition skill = skill("render-me", "Render Me");
        DefaultSkillRegistry registry = new DefaultSkillRegistry(Flux::empty, repository);
        StepVerifier.create(registry.register(skill)).verifyComplete();

        StepVerifier.create(registry.renderInstructions(List.of("render-me")))
                .assertNext(blocks -> {
                    assertEquals(1, blocks.size());
                    assertTrue(blocks.get(0).contains("### Skill: Render Me"), blocks.get(0));
                    assertTrue(blocks.get(0).contains("Do the work."), blocks.get(0));
                    assertTrue(blocks.get(0).contains("crm.query"), blocks.get(0));
                })
                .verifyComplete();

        StepVerifier.create(registry.renderInstructions(List.of("unknown")))
                .expectError()
                .verify();
        StepVerifier.create(registry.list().collectList())
                .assertNext(skills -> assertFalse(skills.isEmpty()))
                .verifyComplete();
    }

    private SkillDefinition skill(String skillId, String name) {
        Instant now = Instant.now();
        return new SkillDefinition(skillId, name, "Test skill " + name, "1.0.0", "Do the work.",
                List.of("crm.query"), Map.of(), Map.of(), Map.of(), "test", true, now, now);
    }
}
