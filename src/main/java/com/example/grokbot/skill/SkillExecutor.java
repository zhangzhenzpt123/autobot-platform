package com.example.grokbot.skill;

import com.example.grokbot.skill.domain.SkillDefinition;
import java.util.Map;
import reactor.core.publisher.Mono;

/** Turns a skill + inputs into an executable agent goal (and optional preflight checks). */
public interface SkillExecutor {

    Mono<SkillExecutionResult> execute(SkillExecutionCommand command);

    record SkillExecutionCommand(
            String userId,
            String botId,
            String skillId,
            String taskId,
            Map<String, Object> input) {
        public SkillExecutionCommand {
            input = input == null ? Map.of() : Map.copyOf(input);
        }
    }

    record SkillExecutionResult(
            SkillDefinition skill,
            String goal,
            String renderedInstructions,
            Map<String, Object> validatedInput) {
        public SkillExecutionResult {
            validatedInput = validatedInput == null ? Map.of() : Map.copyOf(validatedInput);
        }
    }
}
