package com.example.grokbot.skill;

import com.example.grokbot.skill.domain.SkillDefinition;
import reactor.core.publisher.Mono;

/** Parses Markdown + YAML front matter skill documents. */
public interface SkillParser {

    Mono<SkillDefinition> parse(String markdown, String source);

    String renderMarkdown(SkillDefinition skill);
}
