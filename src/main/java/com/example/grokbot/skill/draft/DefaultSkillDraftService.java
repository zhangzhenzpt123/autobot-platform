package com.example.grokbot.skill.draft;

import com.example.grokbot.common.error.InvalidRequestException;
import com.example.grokbot.common.util.Texts;
import com.example.grokbot.skill.SkillDraftService;
import com.example.grokbot.skill.SkillParser;
import com.example.grokbot.skill.SkillRegistry;
import com.example.grokbot.skill.domain.SkillDefinition;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Mono;

/** Builds a disabled skill draft from a recorded demonstration. */
@Service
public class DefaultSkillDraftService implements SkillDraftService {

    private static final int MAX_STEPS = 60;

    private final SkillParser parser;
    private final SkillRegistry registry;
    private final Clock clock;

    public DefaultSkillDraftService(SkillParser parser, SkillRegistry registry, Clock clock) {
        this.parser = parser;
        this.registry = registry;
        this.clock = clock;
    }

    @Override
    public Mono<SkillDefinition> createDraft(DraftCommand command) {
        return Mono.defer(() -> {
            validate(command);
            String markdown = renderMarkdown(command);
            return parser.parse(markdown, "demonstration:" + Texts.slug(command.name()))
                    .map(parsed -> new SkillDefinition(parsed.skillId(), parsed.name(),
                            parsed.description(), "0.1.0", parsed.instructions(),
                            parsed.requiredTools(), parsed.inputSchema(), parsed.outputSchema(),
                            parsed.safetyPolicy(), parsed.source(), false,
                            parsed.createdAt(), Instant.now(clock)))
                    .flatMap(draft -> registry.register(draft).thenReturn(draft));
        });
    }

    @Override
    public String renderMarkdown(DraftCommand command) {
        validate(command);
        List<String> steps = new ArrayList<>();
        int index = 1;
        for (DemonstrationStep step : command.steps()) {
            steps.add(index++ + ". " + describe(step));
        }
        List<String> rules = new ArrayList<>();
        if (!command.rules().isEmpty()) {
            command.rules().forEach(rule -> rules.add("- " + rule.strip()));
        }
        rules.add("- This skill was generated from a demonstration: review it before enabling.");
        rules.add("- Ask for human approval before any external side effect.");
        rules.add("- Never fabricate missing information; stop and ask when an expected element is absent.");

        Map<String, Object> safety = new LinkedHashMap<>();
        safety.put("requires_approval", true);
        safety.put("generated_from", "demonstration");
        safety.put("review_status", "pending");

        List<String> requiredTools = command.requiredTools().isEmpty()
                ? List.of("browser.navigate", "browser.extract") : command.requiredTools();

        StringBuilder markdown = new StringBuilder();
        markdown.append("---\n");
        markdown.append("skill_id: ").append(Texts.slug(command.name())).append("-demonstrated\n");
        markdown.append("name: ").append(command.name().strip()).append('\n');
        markdown.append("description: ").append(command.description() == null
                ? "Skill drafted from a user demonstration" : command.description().strip()).append('\n');
        markdown.append("version: 0.1.0\n");
        markdown.append("required_tools:\n");
        for (String tool : requiredTools) {
            markdown.append("  - ").append(tool).append('\n');
        }
        if (!command.inputSchema().isEmpty()) {
            markdown.append("input_schema:\n");
            appendSchema(markdown, command.inputSchema(), 2);
        }
        markdown.append("safety_policy:\n");
        appendSchema(markdown, safety, 2);
        markdown.append("enabled: false\n");
        markdown.append("---\n\n");
        markdown.append("# Workflow\n\n");
        steps.forEach(step -> markdown.append(step).append('\n'));
        markdown.append("\n# Rules\n\n");
        rules.forEach(rule -> markdown.append(rule).append('\n'));
        markdown.append("\n# Review checklist\n\n");
        markdown.append("- Verify every step selector still matches the target application.\n");
        markdown.append("- Confirm the approval boundary for each external action.\n");
        markdown.append("- Enable the skill only after a human successfully replays it.\n");
        return markdown.toString();
    }

    private void validate(DraftCommand command) {
        if (command == null) {
            throw new InvalidRequestException("Draft command is required");
        }
        if (Texts.isBlank(command.name())) {
            throw new InvalidRequestException("Draft name is required");
        }
        if (command.steps().isEmpty()) {
            throw new InvalidRequestException("A demonstration must contain at least one step");
        }
        if (command.steps().size() > MAX_STEPS) {
            throw new InvalidRequestException("A demonstration cannot exceed " + MAX_STEPS + " steps");
        }
        for (DemonstrationStep step : command.steps()) {
            if (step == null || Texts.isBlank(step.action())) {
                throw new InvalidRequestException("Every demonstration step requires an action");
            }
        }
    }

    private String describe(DemonstrationStep step) {
        StringBuilder description = new StringBuilder();
        description.append(step.action().strip());
        if (!Texts.isBlank(step.selector())) {
            description.append(" on selector '").append(step.selector().strip()).append('\'');
        }
        if (!Texts.isBlank(step.value())) {
            description.append(" with value \"").append(step.value().strip()).append('"');
        }
        if (!Texts.isBlank(step.note())) {
            description.append(" (").append(step.note().strip()).append(')');
        }
        return description.toString();
    }

    private void appendSchema(StringBuilder markdown, Map<String, Object> values, int indent) {
        String padding = " ".repeat(indent);
        values.forEach((key, value) -> {
            if (value instanceof Map<?, ?> nested) {
                markdown.append(padding).append(key).append(":\n");
                Map<String, Object> converted = new LinkedHashMap<>();
                nested.forEach((nestedKey, nestedValue) -> converted.put(String.valueOf(nestedKey), nestedValue));
                appendSchema(markdown, converted, indent + 2);
            } else if (value instanceof List<?> list) {
                markdown.append(padding).append(key).append(":\n");
                for (Object item : list) {
                    markdown.append(padding).append("  - ").append(item).append('\n');
                }
            } else {
                markdown.append(padding).append(key).append(": ")
                        .append(value == null ? "null" : value).append('\n');
            }
        });
    }
}
