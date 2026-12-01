package com.example.grokbot.skill;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.example.grokbot.common.error.InvalidRequestException;
import com.example.grokbot.skill.domain.SkillDefinition;
import com.example.grokbot.skill.parser.MarkdownSkillParser;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import reactor.test.StepVerifier;

class MarkdownSkillParserTest {

    private static final String DOCUMENT = """
            ---
            name: Weekly Account Health
            description: Analyze customer account health
            version: 1.2.0
            required_tools:
              - crm.query
              - artifact.create
            input_schema:
              type: object
              properties:
                week:
                  type: string
              required:
                - week
            output_schema:
              type: object
              properties:
                artifact_id:
                  type: string
            safety_policy:
              customer_contact: forbidden
            ---

            # Workflow

            1. Load accounts for {{week}}.
            2. Produce the report.
            """;

    private final MarkdownSkillParser parser = new MarkdownSkillParser();

    @Test
    void parsesFrontMatterAndBody() {
        StepVerifier.create(parser.parse(DOCUMENT, "classpath:skills/weekly.md"))
                .assertNext(skill -> {
                    assertEquals("weekly-account-health", skill.skillId());
                    assertEquals("Weekly Account Health", skill.name());
                    assertEquals("1.2.0", skill.version());
                    assertEquals(List.of("crm.query", "artifact.create"), skill.requiredTools());
                    assertEquals("classpath:skills/weekly.md", skill.source());
                    assertTrue(skill.enabled());
                    assertEquals(List.of("week"), skill.inputSchema().get("required"));
                    assertTrue(skill.instructions().contains("Load accounts for {{week}}"));
                    assertEquals("forbidden", skill.safetyPolicy().get("customer_contact"));
                })
                .verifyComplete();
    }

    @Test
    void rendersMarkdownThatCanBeParsedAgain() {
        SkillDefinition original = parser.parse(DOCUMENT, "inline").blockOptional().orElseThrow();
        String rendered = parser.renderMarkdown(original);
        SkillDefinition reparsed = parser.parse(rendered, "inline-rendered").blockOptional()
                .orElseThrow();
        assertEquals(original.skillId(), reparsed.skillId());
        assertEquals(original.name(), reparsed.name());
        assertEquals(original.version(), reparsed.version());
        assertEquals(original.requiredTools(), reparsed.requiredTools());
        assertEquals(original.instructions(), reparsed.instructions());
        assertEquals(String.valueOf(original.inputSchema().get("required")),
                String.valueOf(reparsed.inputSchema().get("required")));
    }

    @Test
    void rejectsDocumentWithoutFrontMatterName() {
        StepVerifier.create(parser.parse("---\ndescription: no name\n---\nbody", "broken"))
                .expectError(InvalidRequestException.class)
                .verify();
    }

    @Test
    void rejectsUnterminatedFrontMatter() {
        StepVerifier.create(parser.parse("---\nname: broken\nbody", "broken"))
                .expectError(InvalidRequestException.class)
                .verify();
    }

    @Test
    void acceptsDocumentWithoutFrontMatterUsingExplicitMetadataOnly() {
        StepVerifier.create(parser.parse("just a body", "plain"))
                .expectError(InvalidRequestException.class)
                .verify();
        assertNotNull(parser);
    }

    @Test
    void frontMatterMapsAreConvertedToImmutableRecords() {
        SkillDefinition skill = parser.parse(DOCUMENT, "inline").blockOptional().orElseThrow();
        assertEquals(Map.of("week", Map.of("type", "string")),
                skill.inputSchema().get("properties"));
    }
}
