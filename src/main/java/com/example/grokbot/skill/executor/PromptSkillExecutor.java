package com.example.grokbot.skill.executor;

import com.example.grokbot.common.error.InvalidRequestException;
import com.example.grokbot.common.util.JsonUtils;
import com.example.grokbot.common.util.Texts;
import com.example.grokbot.skill.SkillExecutor;
import com.example.grokbot.skill.SkillRegistry;
import com.example.grokbot.skill.domain.SkillDefinition;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;

/**
 * Renders a skill into an executable agent goal. Required input keys are validated against the
 * skill {@code input_schema} ({@code properties} + {@code required}); placeholders such as
 * {@code {{account_id}}} in the instructions are substituted before the goal is produced.
 */
@Component
public class PromptSkillExecutor implements SkillExecutor {

    private final SkillRegistry registry;

    public PromptSkillExecutor(SkillRegistry registry) {
        this.registry = registry;
    }

    @Override
    public Mono<SkillExecutionResult> execute(SkillExecutionCommand command) {
        return Mono.defer(() -> {
            if (command == null || command.skillId() == null || command.skillId().isBlank()) {
                return Mono.error(new InvalidRequestException("skillId is required to execute a skill"));
            }
            return registry.getRequired(command.skillId())
                    .map(skill -> {
                        Map<String, Object> validated = validateInput(skill, command.input());
                        String rendered = renderInstructions(skill, validated);
                        return new SkillExecutionResult(skill, buildGoal(skill, validated, rendered),
                                rendered, validated);
                    });
        }).subscribeOn(Schedulers.boundedElastic());
    }

    private Map<String, Object> validateInput(SkillDefinition skill, Map<String, Object> input) {
        Map<String, Object> source = input == null ? Map.of() : input;
        Map<String, Object> schema = skill.inputSchema();
        Map<String, Object> properties = asMap(schema.get("properties"));
        List<String> required = asStringList(schema.get("required"));
        Map<String, Object> validated = new LinkedHashMap<>(source);
        for (String key : required) {
            Object value = validated.get(key);
            if (value == null || (value instanceof String text && text.isBlank())) {
                throw new InvalidRequestException("Missing required skill input '" + key + "' for skill "
                        + skill.skillId());
            }
        }
        for (Map.Entry<String, Object> entry : properties.entrySet()) {
            Object value = validated.get(entry.getKey());
            if (value == null) {
                continue;
            }
            Map<String, Object> property = asMap(entry.getValue());
            String expectedType = stringValue(property.get("type"));
            Object coerced = coerce(entry.getKey(), expectedType, value);
            validated.put(entry.getKey(), coerced);
        }
        return Map.copyOf(validated);
    }

    private Object coerce(String key, String expectedType, Object value) {
        if (expectedType == null || expectedType.isBlank()) {
            return value;
        }
        String type = expectedType.toLowerCase(Locale.ROOT);
        try {
            return switch (type) {
                case "integer" -> value instanceof Number number ? number.longValue()
                        : Long.parseLong(String.valueOf(value).strip());
                case "number" -> value instanceof Number number ? number.doubleValue()
                        : Double.parseDouble(String.valueOf(value).strip());
                case "boolean" -> value instanceof Boolean bool ? bool
                        : Boolean.parseBoolean(String.valueOf(value).strip().toLowerCase(Locale.ROOT));
                case "string" -> value instanceof String ? value : String.valueOf(value);
                case "array" -> value instanceof List<?> ? value : List.of(value);
                default -> value;
            };
        } catch (RuntimeException error) {
            throw new InvalidRequestException("Invalid value for skill input '" + key + "' (expected "
                    + type + ")");
        }
    }

    private String renderInstructions(SkillDefinition skill, Map<String, Object> input) {
        String rendered = skill.instructions() == null ? "" : skill.instructions();
        for (Map.Entry<String, Object> entry : input.entrySet()) {
            String literal = entry.getValue() instanceof Map || entry.getValue() instanceof List
                    ? JsonUtils.write(entry.getValue()) : String.valueOf(entry.getValue());
            rendered = rendered.replace("{{" + entry.getKey() + "}}", literal)
                    .replace("{{ " + entry.getKey() + " }}", literal)
                    .replace("${" + entry.getKey() + "}", literal);
        }
        return rendered.strip();
    }

    private String buildGoal(SkillDefinition skill, Map<String, Object> input, String rendered) {
        StringBuilder goal = new StringBuilder();
        goal.append("Execute skill \"").append(skill.name()).append('"');
        if (!Texts.isBlank(skill.version())) {
            goal.append(" (v").append(skill.version()).append(')');
        }
        if (!Texts.isBlank(skill.description())) {
            goal.append(": ").append(skill.description());
        }
        goal.append("\n\n## Inputs\n").append(JsonUtils.write(input));
        goal.append("\n\n## Instructions\n").append(rendered);
        if (!skill.requiredTools().isEmpty()) {
            goal.append("\n\n## Required tools\n");
            for (String tool : skill.requiredTools()) {
                goal.append("- ").append(tool).append('\n');
            }
        }
        if (!skill.safetyPolicy().isEmpty()) {
            goal.append("\n## Safety policy\n").append(JsonUtils.write(skill.safetyPolicy())).append('\n');
        }
        return goal.toString().stripTrailing();
    }

    private static String stringValue(Object value) {
        return value == null ? null : String.valueOf(value);
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> asMap(Object value) {
        if (value instanceof Map<?, ?> map) {
            Map<String, Object> result = new LinkedHashMap<>();
            map.forEach((key, item) -> result.put(String.valueOf(key), item));
            return result;
        }
        return Map.of();
    }

    private static List<String> asStringList(Object value) {
        if (value instanceof List<?> list) {
            List<String> result = new ArrayList<>();
            for (Object item : list) {
                if (item != null && !String.valueOf(item).isBlank()) {
                    result.add(String.valueOf(item).strip());
                }
            }
            return result;
        }
        return List.of();
    }
}
