package com.example.grokbot.skill;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.example.grokbot.common.error.InvalidRequestException;
import com.example.grokbot.infrastructure.config.AutoBotProperties;
import com.example.grokbot.skill.domain.SkillDefinition;
import com.example.grokbot.skill.parser.MarkdownSkillParser;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import reactor.core.publisher.Mono;

class SkillInstallServiceTest {

    private static final String SKILL = """
            ---
            skill_id: custom-release-notes
            name: 发布说明助手
            description: 生成结构化发布说明
            version: 1.2.0
            required_tools:
              - fs.read
            ---

            # 步骤

            1. 读取变更列表
            2. 按模块归纳亮点
            """;

    @TempDir
    Path tempDir;

    private SkillRegistry registry;
    private SkillInstallService service;

    @BeforeEach
    void setUp() {
        registry = mock(SkillRegistry.class);
        when(registry.register(any())).thenReturn(Mono.empty());
        when(registry.unregister(any())).thenReturn(Mono.empty());
        AutoBotProperties properties = new AutoBotProperties();
        properties.getSkills().setInstallDir(tempDir.toString());
        service = new SkillInstallService(new MarkdownSkillParser(), registry, properties);
    }

    @Test
    void installsValidSkillToManagedDirectory() throws Exception {
        SkillDefinition skill = service.install(SKILL).block();

        assertThat(skill).isNotNull();
        assertThat(skill.skillId()).isEqualTo("custom-release-notes");
        assertThat(skill.name()).isEqualTo("发布说明助手");
        assertThat(Files.exists(tempDir.resolve("custom-release-notes.md"))).isTrue();
        verify(registry).register(any());

        List<SkillInstallService.InstalledSkill> installed = service.installed().collectList()
                .block();
        assertThat(installed).hasSize(1);
        assertThat(installed.get(0).skillId()).isEqualTo("custom-release-notes");
    }

    @Test
    void uninstallRemovesFileAndUnregisters() throws Exception {
        service.install(SKILL).block();

        service.uninstall("custom-release-notes").block();

        assertThat(Files.exists(tempDir.resolve("custom-release-notes.md"))).isFalse();
        verify(registry).unregister("custom-release-notes");
    }

    @Test
    void rejectsInvalidDocumentsAndUnknownUninstall() {
        assertThatThrownBy(() -> service.install("not a skill document").block())
                .isInstanceOf(InvalidRequestException.class)
                .hasMessageContaining("name");

        assertThatThrownBy(() -> service.install("   ").block())
                .isInstanceOf(InvalidRequestException.class);

        assertThatThrownBy(() -> service.uninstall("missing").block())
                .isInstanceOf(com.example.grokbot.common.error.NotFoundException.class);
    }
}
