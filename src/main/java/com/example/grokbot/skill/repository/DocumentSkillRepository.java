package com.example.grokbot.skill.repository;

import com.example.grokbot.common.persistence.Collections;
import com.example.grokbot.infrastructure.persistence.DocumentStore;
import com.example.grokbot.skill.domain.SkillDefinition;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

/** {@link SkillRepository} adapter on the shared document store (collection {@code skills}). */
@Component
public class DocumentSkillRepository implements SkillRepository {

    private static final String COLLECTION = Collections.SKILLS;

    private final DocumentStore store;

    public DocumentSkillRepository(DocumentStore store) {
        this.store = store;
    }

    @Override
    public Mono<SkillDefinition> save(SkillDefinition skill) {
        if (skill == null || skill.skillId() == null || skill.skillId().isBlank()) {
            return Mono.error(new IllegalArgumentException("skillId is required"));
        }
        return store.save(COLLECTION, skill.skillId(), skill);
    }

    @Override
    public Mono<SkillDefinition> findById(String skillId) {
        if (skillId == null || skillId.isBlank()) {
            return Mono.empty();
        }
        return store.findById(COLLECTION, skillId, SkillDefinition.class)
                .flatMap(found -> found.map(Mono::just).orElseGet(Mono::empty));
    }

    @Override
    public Flux<SkillDefinition> findAll() {
        return store.find(COLLECTION, java.util.Map.of(), java.util.Map.of("skillId", 1), 0, 0,
                SkillDefinition.class);
    }

    @Override
    public Mono<Void> delete(String skillId) {
        if (skillId == null || skillId.isBlank()) {
            return Mono.empty();
        }
        return store.delete(COLLECTION, java.util.Map.of("_id", skillId)).then();
    }
}
