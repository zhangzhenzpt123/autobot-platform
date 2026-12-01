package com.example.grokbot.skill;

import com.example.grokbot.common.error.InvalidRequestException;
import com.example.grokbot.common.error.NotFoundException;
import com.example.grokbot.common.util.Texts;
import com.example.grokbot.infrastructure.config.AutoBotProperties;
import com.example.grokbot.skill.domain.SkillDefinition;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.Instant;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;

/**
 * Installs third-party skills from the console/API.
 *
 * <p>An installed skill is validated by the normal {@link SkillParser} (YAML front matter +
 * Markdown body), written to the managed skills directory so it survives restarts and reloads, and
 * registered immediately. Only files inside that directory can be deleted, so builtin/classpath
 * skills are never touched.
 */
@Service
public class SkillInstallService {

    private static final Logger log = LoggerFactory.getLogger(SkillInstallService.class);

    private static final int MAX_CHARS = 256_000;

    private final SkillParser parser;
    private final SkillRegistry registry;
    private final Path installDir;

    public SkillInstallService(SkillParser parser, SkillRegistry registry,
            AutoBotProperties properties) {
        this.parser = parser;
        this.registry = registry;
        this.installDir = Paths.get(Texts.isBlank(properties.getSkills().getInstallDir())
                        ? "./skills" : properties.getSkills().getInstallDir())
                .toAbsolutePath().normalize();
    }

    /** Installed skill descriptor for the console. */
    public record InstalledSkill(String skillId, String name, String fileName,
            String updatedAt) {
    }

    public Mono<SkillDefinition> install(String markdown) {
        if (Texts.isBlank(markdown)) {
            return Mono.error(new InvalidRequestException("Skill Markdown is required"));
        }
        if (markdown.length() > MAX_CHARS) {
            return Mono.error(new InvalidRequestException("Skill document is too large (max "
                    + MAX_CHARS + " characters)"));
        }
        return parser.parse(markdown, "installed")
                .flatMap(skill -> Mono.fromCallable(() -> write(skill, markdown))
                        .subscribeOn(Schedulers.boundedElastic())
                        .then(registry.register(skill))
                        .thenReturn(skill));
    }

    public Mono<String> uninstall(String skillId) {
        return Mono.fromCallable(() -> {
                    Path file = fileFor(skillId);
                    if (!Files.exists(file)) {
                        throw new NotFoundException("installed skill", skillId);
                    }
                    Files.delete(file);
                    return skillId;
                })
                .subscribeOn(Schedulers.boundedElastic())
                .flatMap(id -> registry.unregister(id).thenReturn(id));
    }

    public Flux<InstalledSkill> installed() {
        return Flux.defer(() -> {
            if (!Files.isDirectory(installDir)) {
                return Flux.empty();
            }
            List<Path> files;
            try (var stream = Files.list(installDir)) {
                files = stream.filter(path -> path.getFileName().toString().endsWith(".md"))
                        .toList();
            } catch (IOException error) {
                log.warn("Unable to list installed skills in {}: {}", installDir,
                        error.toString());
                return Flux.empty();
            }
            return Flux.fromIterable(files).concatMap(this::describe);
        });
    }

    public Path installDir() {
        return installDir;
    }

    private SkillDefinition write(SkillDefinition skill, String markdown) throws IOException {
        if (Texts.isBlank(skill.skillId())) {
            throw new InvalidRequestException("Skill document requires a skill_id");
        }
        Files.createDirectories(installDir);
        Path file = fileFor(skill.skillId());
        if (!file.startsWith(installDir)) {
            throw new InvalidRequestException("Invalid skill id: " + skill.skillId());
        }
        Files.writeString(file, markdown, StandardCharsets.UTF_8);
        log.info("Installed skill '{}' at {}", skill.skillId(), file);
        return skill;
    }

    private Mono<InstalledSkill> describe(Path file) {
        return Mono.fromCallable(() -> Files.readString(file, StandardCharsets.UTF_8))
                .subscribeOn(Schedulers.boundedElastic())
                .flatMap(markdown -> parser.parse(markdown, "installed:" + file.getFileName()))
                .map(skill -> new InstalledSkill(skill.skillId(), skill.name(),
                        file.getFileName().toString(),
                        Instant.ofEpochMilli(file.toFile().lastModified()).toString()))
                .onErrorResume(error -> {
                    log.debug("Skipping unreadable installed skill {}: {}", file,
                            error.toString());
                    return Mono.empty();
                });
    }

    private Path fileFor(String skillId) {
        String name = Texts.slug(skillId) + ".md";
        return installDir.resolve(name).normalize();
    }
}
