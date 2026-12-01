package com.example.grokbot.skill;

import com.example.grokbot.skill.domain.SkillDefinition;
import java.util.List;
import java.util.Map;
import reactor.core.publisher.Mono;

/**
 * Teach by Demonstration: turns a recorded sequence of user actions into a reviewable skill draft.
 *
 * <p>A demonstration is not a raw click recording: decision rules, exception handling and approval
 * boundaries are captured explicitly in the draft so a human can review and enable it. Drafts are
 * persisted disabled; agents only use them after a human verifies and enables them.
 */
public interface SkillDraftService {

    Mono<SkillDefinition> createDraft(DraftCommand command);

    /** Render the Markdown + YAML document that would be persisted (also used for previews). */
    String renderMarkdown(DraftCommand command);

    record DraftCommand(
            String userId,
            String name,
            String description,
            List<DemonstrationStep> steps,
            List<String> rules,
            List<String> requiredTools,
            Map<String, Object> inputSchema) {

        public DraftCommand {
            steps = steps == null ? List.of() : List.copyOf(steps);
            rules = rules == null ? List.of() : List.copyOf(rules);
            requiredTools = requiredTools == null ? List.of() : List.copyOf(requiredTools);
            inputSchema = inputSchema == null ? Map.of() : Map.copyOf(inputSchema);
        }
    }

    record DemonstrationStep(String action, String selector, String value, String note) {
    }
}
