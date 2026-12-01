package com.example.grokbot.skill.registry;

import com.example.grokbot.common.error.InvalidRequestException;
import com.example.grokbot.common.util.Texts;
import com.example.grokbot.skill.SkillLoader;
import com.example.grokbot.skill.SkillRegistry;
import com.example.grokbot.skill.domain.SkillDefinition;
import com.example.grokbot.skill.repository.SkillRepository;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;

/**
 * In-memory skill index backed by {@link SkillRepository}. {@code reload()} re-scans the configured
 * locations, persists every discovered definition and merges definitions that only exist in
 * storage (registered through the API), so a reload never loses persisted skills.
 */
@Component
public class DefaultSkillRegistry implements SkillRegistry {

    private static final Logger log = LoggerFactory.getLogger(DefaultSkillRegistry.class);

    private final ConcurrentHashMap<String, SkillDefinition> index = new ConcurrentHashMap<>();
    private final SkillLoader loader;
    private final SkillRepository repository;

    public DefaultSkillRegistry(SkillLoader loader, SkillRepository repository) {
        this.loader = loader;
        this.repository = repository;
    }

    @Override
    public Mono<Void> register(SkillDefinition skill) {
        return Mono.defer(() -> {
            if (skill == null || skill.skillId() == null || skill.skillId().isBlank()) {
                return Mono.error(new InvalidRequestException("skillId is required to register a skill"));
            }
            index.put(skill.skillId(), skill);
            return repository.save(skill).then();
        }).subscribeOn(Schedulers.boundedElastic());
    }

    @Override
    public Mono<Void> unregister(String skillId) {
        return Mono.fromRunnable(() -> index.remove(skillId))
                .then(repository.delete(skillId))
                .subscribeOn(Schedulers.boundedElastic());
    }

    @Override
    public Mono<SkillDefinition> get(String skillId) {
        return Mono.justOrEmpty(skillId == null ? null : index.get(skillId));
    }

    @Override
    public Flux<SkillDefinition> list() {
        return Flux.fromIterable(index.values())
                .sort(Comparator.comparing(SkillDefinition::skillId));
    }

    @Override
    public Mono<Integer> reload() {
        return loader.loadAll()
                .concatMap(skill -> repository.save(skill)
                        .doOnNext(saved -> index.put(saved.skillId(), saved))
                        .thenReturn(skill))
                .then(repository.findAll()
                        .doOnNext(skill -> index.putIfAbsent(skill.skillId(), skill))
                        .then())
                .then(Mono.fromSupplier(() -> {
                    log.info("Skill registry reloaded: {} skills available", index.size());
                    return index.size();
                }))
                .subscribeOn(Schedulers.boundedElastic());
    }

    @Override
    public Mono<List<String>> renderInstructions(List<String> skillIds) {
        if (skillIds == null || skillIds.isEmpty()) {
            return Mono.just(List.of());
        }
        return Flux.fromIterable(skillIds)
                .concatMap(this::getRequired)
                .map(this::renderOne)
                .collectList()
                .subscribeOn(Schedulers.boundedElastic());
    }

    private String renderOne(SkillDefinition skill) {
        StringBuilder block = new StringBuilder();
        block.append("### Skill: ").append(skill.name());
        if (!Texts.isBlank(skill.version())) {
            block.append(" (v").append(skill.version()).append(')');
        }
        block.append('\n');
        if (!Texts.isBlank(skill.description())) {
            block.append(skill.description()).append('\n');
        }
        block.append(skill.instructions() == null ? "" : skill.instructions()).append('\n');
        if (!skill.requiredTools().isEmpty()) {
            block.append("Required tools: ").append(String.join(", ", skill.requiredTools())).append('\n');
        }
        return block.toString().stripTrailing();
    }
}
