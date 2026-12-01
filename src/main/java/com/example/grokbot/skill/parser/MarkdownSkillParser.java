package com.example.grokbot.skill.parser;

import com.example.grokbot.common.error.InvalidRequestException;
import com.example.grokbot.common.util.Texts;
import com.example.grokbot.skill.SkillParser;
import com.example.grokbot.skill.domain.SkillDefinition;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.springframework.stereotype.Component;
import org.yaml.snakeyaml.DumperOptions;
import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.constructor.SafeConstructor;
import org.yaml.snakeyaml.representer.Representer;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;

/**
 * Parses Markdown + YAML front matter skill documents. Recognised front matter keys:
 * {@code skill_id/id, name, description, version, required_tools, input_schema, output_schema,
 * safety_policy, enabled}. The Markdown body becomes the reusable instructions rendered into the
 * agent goal.
 */
@Component
public class MarkdownSkillParser implements SkillParser {

    private static final String FRONT_MATTER = "---";

    /** SnakeYAML instances are not thread safe; access is guarded by {@link #readerLock}. */
    private final Yaml reader = new Yaml(new SafeConstructor(new LoaderOptions()));
    private final Object readerLock = new Object();

    @Override
    public Mono<SkillDefinition> parse(String markdown, String source) {
        return Mono.fromCallable(() -> parseSync(markdown, source))
                .subscribeOn(Schedulers.boundedElastic());
    }

    @Override
    public String renderMarkdown(SkillDefinition skill) {
        if (skill == null) {
            return "";
        }
        Map<String, Object> frontMatter = new LinkedHashMap<>();
        frontMatter.put("name", skill.name() == null ? "" : skill.name());
        frontMatter.put("description", skill.description() == null ? "" : skill.description());
        frontMatter.put("version", skill.version() == null ? "1.0.0" : skill.version());
        if (!skill.requiredTools().isEmpty()) {
            frontMatter.put("required_tools", skill.requiredTools());
        }
        if (!skill.inputSchema().isEmpty()) {
            frontMatter.put("input_schema", skill.inputSchema());
        }
        if (!skill.outputSchema().isEmpty()) {
            frontMatter.put("output_schema", skill.outputSchema());
        }
        if (!skill.safetyPolicy().isEmpty()) {
            frontMatter.put("safety_policy", skill.safetyPolicy());
        }
        DumperOptions options = new DumperOptions();
        options.setDefaultFlowStyle(DumperOptions.FlowStyle.BLOCK);
        options.setPrettyFlow(true);
        options.setIndent(2);
        Yaml writer = new Yaml(new SafeConstructor(new LoaderOptions()), new Representer(options), options);
        String yaml = writer.dump(frontMatter);
        return FRONT_MATTER + "\n" + yaml + FRONT_MATTER + "\n\n"
                + (skill.instructions() == null ? "" : skill.instructions().strip()) + "\n";
    }

    private SkillDefinition parseSync(String markdown, String source) {
        if (markdown == null || markdown.isBlank()) {
            throw new InvalidRequestException("Skill document must not be empty: " + source);
        }
        String normalized = markdown.replace("\r\n", "\n").replace('\r', '\n');
        String[] lines = normalized.split("\n", -1);
        Map<String, Object> frontMatter = Map.of();
        String body = normalized.strip();
        if (lines.length > 0 && FRONT_MATTER.equals(lines[0].strip())) {
            int end = -1;
            for (int i = 1; i < lines.length; i++) {
                String trimmed = lines[i].strip();
                if (FRONT_MATTER.equals(trimmed) || "...".equals(trimmed)) {
                    end = i;
                    break;
                }
            }
            if (end < 0) {
                throw new InvalidRequestException("Unterminated YAML front matter in skill document: " + source);
            }
            String yamlText = String.join("\n", Arrays.copyOfRange(lines, 1, end));
            frontMatter = parseFrontMatter(yamlText, source);
            body = String.join("\n", Arrays.copyOfRange(lines, end + 1, lines.length)).strip();
        }
        String name = string(frontMatter, "name");
        if (name == null || name.isBlank()) {
            throw new InvalidRequestException("Skill document is missing the front matter 'name': " + source);
        }
        String skillId = firstNonBlank(string(frontMatter, "skill_id"), string(frontMatter, "id"));
        if (skillId == null || skillId.isBlank()) {
            skillId = Texts.slug(name);
        } else {
            skillId = Texts.slug(skillId);
        }
        String version = firstNonBlank(string(frontMatter, "version"), "1.0.0");
        Instant now = Instant.now();
        return new SkillDefinition(skillId, name.strip(), string(frontMatter, "description"), version,
                body, stringList(frontMatter.get("required_tools")),
                map(frontMatter.get("input_schema")), map(frontMatter.get("output_schema")),
                map(frontMatter.get("safety_policy")), source == null ? "inline" : source,
                booleanValue(frontMatter.get("enabled"), true), now, now);
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> parseFrontMatter(String yamlText, String source) {
        try {
            Object loaded;
            synchronized (readerLock) {
                loaded = reader.load(yamlText);
            }
            if (loaded == null) {
                return Map.of();
            }
            if (!(loaded instanceof Map<?, ?> map)) {
                throw new InvalidRequestException("Skill front matter must be a YAML mapping: " + source);
            }
            Map<String, Object> result = new LinkedHashMap<>();
            map.forEach((key, value) -> result.put(String.valueOf(key), value));
            return result;
        } catch (InvalidRequestException error) {
            throw error;
        } catch (RuntimeException error) {
            throw new InvalidRequestException("Invalid YAML front matter in skill document " + source
                    + ": " + error.getMessage());
        }
    }

    private static String string(Map<String, Object> map, String key) {
        Object value = map.get(key);
        return value == null ? null : String.valueOf(value);
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> map(Object value) {
        if (value instanceof Map<?, ?> map) {
            Map<String, Object> result = new LinkedHashMap<>();
            map.forEach((key, item) -> result.put(String.valueOf(key), item));
            return result;
        }
        return Map.of();
    }

    private static List<String> stringList(Object value) {
        if (value instanceof List<?> list) {
            List<String> result = new ArrayList<>();
            for (Object item : list) {
                if (item != null && !String.valueOf(item).isBlank()) {
                    result.add(String.valueOf(item).strip());
                }
            }
            return List.copyOf(result);
        }
        return List.of();
    }

    private static boolean booleanValue(Object value, boolean fallback) {
        if (value instanceof Boolean bool) {
            return bool;
        }
        if (value != null) {
            return Boolean.parseBoolean(String.valueOf(value).toLowerCase(Locale.ROOT));
        }
        return fallback;
    }

    private static String firstNonBlank(String first, String second) {
        return first != null && !first.isBlank() ? first : second;
    }
}
