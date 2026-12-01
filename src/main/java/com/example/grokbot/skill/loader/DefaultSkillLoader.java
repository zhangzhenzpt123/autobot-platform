package com.example.grokbot.skill.loader;

import com.example.grokbot.infrastructure.config.AutoBotProperties;
import com.example.grokbot.skill.SkillLoader;
import com.example.grokbot.skill.SkillParser;
import com.example.grokbot.skill.domain.SkillDefinition;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Stream;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;
import org.springframework.core.io.support.ResourcePatternResolver;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;

/**
 * Discovers skill documents from the configured {@code grokbot.skills.locations} (classpath: and
 * file: prefixes, recursive, {@code .md}/{@code .markdown}). Filesystem scanning and reading run on
 * the bounded elastic scheduler; a malformed document is logged and skipped instead of failing the
 * whole reload.
 */
@Component
public class DefaultSkillLoader implements SkillLoader {

    private static final Logger log = LoggerFactory.getLogger(DefaultSkillLoader.class);
    private static final Set<String> EXTENSIONS = Set.of(".md", ".markdown");

    private final SkillParser parser;
    private final AutoBotProperties properties;
    private final ResourcePatternResolver resolver = new PathMatchingResourcePatternResolver();

    public DefaultSkillLoader(SkillParser parser, AutoBotProperties properties) {
        this.parser = parser;
        this.properties = properties;
    }

    @Override
    public Flux<SkillDefinition> loadAll() {
        List<String> locations = properties.getSkills().getLocations();
        if (locations == null || locations.isEmpty()) {
            return Flux.empty();
        }
        return Flux.fromIterable(locations)
                .concatMap(this::resourcesAt)
                .distinct(Resource::getDescription)
                .flatMap(this::parseResource, 4);
    }

    private Flux<Resource> resourcesAt(String location) {
        if (location == null || location.isBlank()) {
            return Flux.empty();
        }
        return Mono.fromCallable(() -> discover(location.strip()))
                .subscribeOn(Schedulers.boundedElastic())
                .flatMapMany(Flux::fromIterable)
                .onErrorResume(error -> {
                    log.warn("Unable to scan skill location '{}': {}", location, error.toString());
                    return Flux.empty();
                });
    }

    private List<Resource> discover(String location) throws IOException {
        if (location.startsWith("file:")) {
            return discoverFile(location.substring("file:".length()));
        }
        return discoverClasspath(location);
    }

    private List<Resource> discoverFile(String rawPath) throws IOException {
        Path root = Path.of(rawPath);
        if (!Files.exists(root)) {
            log.debug("Skill location does not exist yet: {}", root);
            return List.of();
        }
        List<Resource> resources = new ArrayList<>();
        try (Stream<Path> paths = Files.walk(root)) {
            paths.filter(Files::isRegularFile)
                    .filter(this::isSkillDocument)
                    .sorted(Comparator.comparing(Path::toString))
                    .forEach(path -> resources.add(new FileSystemResource(path)));
        }
        return resources;
    }

    private List<Resource> discoverClasspath(String location) throws IOException {
        String base = location.startsWith("classpath*:") ? location.substring("classpath*:".length())
                : location.startsWith("classpath:") ? location.substring("classpath:".length()) : location;
        base = base.replaceAll("^/+|/+$", "");
        String prefix = "classpath*:" + (base.isEmpty() ? "" : base + "/");
        Set<Resource> resources = new LinkedHashSet<>();
        for (String extension : List.of("md", "markdown")) {
            for (Resource resource : resolver.getResources(prefix + "**/*." + extension)) {
                if (resource.isReadable()) {
                    resources.add(resource);
                }
            }
        }
        List<Resource> result = new ArrayList<>(resources);
        result.sort(Comparator.comparing(Resource::getDescription));
        return result;
    }

    private boolean isSkillDocument(Path path) {
        String name = path.getFileName().toString().toLowerCase(Locale.ROOT);
        return EXTENSIONS.stream().anyMatch(name::endsWith);
    }

    private Mono<SkillDefinition> parseResource(Resource resource) {
        return Mono.fromCallable(() -> {
                    try (var input = resource.getInputStream()) {
                        return new String(input.readAllBytes(), StandardCharsets.UTF_8);
                    }
                })
                .subscribeOn(Schedulers.boundedElastic())
                .flatMap(markdown -> parser.parse(markdown, resource.getDescription()))
                .onErrorResume(error -> {
                    log.warn("Skipping invalid skill document '{}': {}", resource.getDescription(),
                            error.getMessage());
                    return Mono.empty();
                });
    }
}
