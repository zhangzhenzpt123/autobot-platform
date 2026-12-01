package com.example.grokbot.skill;

import com.example.grokbot.skill.domain.SkillDefinition;
import reactor.core.publisher.Flux;

/** Discovers skill documents from classpath and filesystem locations. */
public interface SkillLoader {

    Flux<SkillDefinition> loadAll();
}
