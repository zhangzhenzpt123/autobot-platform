package com.example.grokbot.skill;

import com.example.grokbot.skill.domain.SkillDefinition;
import java.util.List;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

/** In-memory index of loaded skills, refreshed on demand. */
public interface SkillRegistry {

    Mono<Void> register(SkillDefinition skill);

    Mono<Void> unregister(String skillId);

    Mono<SkillDefinition> get(String skillId);

    Flux<SkillDefinition> list();

    Mono<Integer> reload();

    default Mono<SkillDefinition> getRequired(String skillId) {
        return get(skillId).switchIfEmpty(Mono.error(
                new com.example.grokbot.common.error.NotFoundException("skill", skillId)));
    }

    /** Render the instruction block for a set of skills (used by the agent factory). */
    Mono<List<String>> renderInstructions(List<String> skillIds);
}
