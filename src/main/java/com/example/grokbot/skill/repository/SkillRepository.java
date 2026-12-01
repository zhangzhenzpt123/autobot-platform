package com.example.grokbot.skill.repository;

import com.example.grokbot.skill.domain.SkillDefinition;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

/** Persistence port for skill definitions. */
public interface SkillRepository {

    Mono<SkillDefinition> save(SkillDefinition skill);

    Mono<SkillDefinition> findById(String skillId);

    Flux<SkillDefinition> findAll();

    Mono<Void> delete(String skillId);
}
