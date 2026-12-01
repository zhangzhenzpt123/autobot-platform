package com.example.grokbot.skill;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.example.grokbot.infrastructure.config.AutoBotProperties;
import com.example.grokbot.skill.domain.SkillDefinition;
import com.example.grokbot.skill.loader.DefaultSkillLoader;
import com.example.grokbot.skill.parser.MarkdownSkillParser;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import reactor.test.StepVerifier;

class DefaultSkillLoaderTest {

    @Test
    void loadsMarkdownAndMarkdownFilesRecursivelyFromFileLocation(@TempDir Path root) throws Exception {
        Files.writeString(root.resolve("alpha.md"),
                "---\nname: Alpha Skill\ndescription: first\n---\n# Body A\n",
                StandardCharsets.UTF_8);
        Path nested = Files.createDirectories(root.resolve("sub"));
        Files.writeString(nested.resolve("beta.markdown"),
                "---\nname: Beta Skill\ndescription: second\n---\n# Body B\n",
                StandardCharsets.UTF_8);
        Files.writeString(root.resolve("notes.txt"), "ignored", StandardCharsets.UTF_8);
        Files.writeString(root.resolve("broken.md"), "---\nname: Broken\n# no end", StandardCharsets.UTF_8);

        AutoBotProperties properties = new AutoBotProperties();
        properties.getSkills().setLocations(List.of("file:" + root));
        DefaultSkillLoader loader = new DefaultSkillLoader(new MarkdownSkillParser(), properties);

        StepVerifier.create(loader.loadAll().collectList())
                .assertNext(skills -> {
                    assertEquals(2, skills.size(), "invalid document should be skipped: " + skills);
                    List<String> ids = skills.stream().map(SkillDefinition::skillId)
                            .collect(Collectors.toList());
                    assertTrue(ids.contains("alpha-skill"), ids.toString());
                    assertTrue(ids.contains("beta-skill"), ids.toString());
                })
                .verifyComplete();
    }

    @Test
    void loadsShippedClasspathSkills() {
        AutoBotProperties properties = new AutoBotProperties();
        properties.getSkills().setLocations(List.of("classpath:skills"));
        DefaultSkillLoader loader = new DefaultSkillLoader(new MarkdownSkillParser(), properties);

        StepVerifier.create(loader.loadAll().collectList())
                .assertNext(skills -> {
                    assertTrue(skills.size() >= 3, "shipped skills: " + skills);
                    List<String> ids = skills.stream().map(SkillDefinition::skillId).toList();
                    assertTrue(ids.contains("weekly-account-health"), ids.toString());
                    assertTrue(ids.contains("competitor-research"), ids.toString());
                    assertTrue(ids.contains("release-notes"), ids.toString());
                    assertTrue(ids.contains("deliverable-html"), ids.toString());
                    assertTrue(ids.contains("deliverable-drawio"), ids.toString());
                })
                .verifyComplete();
    }
}