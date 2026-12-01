package com.example.grokbot.skill.registry;

import com.example.grokbot.skill.SkillRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import reactor.core.scheduler.Schedulers;

/**
 * Loads the shipped skill documents at startup and persists them. The runner waits for the reload
 * to finish so skills are available as soon as the application is ready; it runs on the startup
 * thread (never on an event loop).
 */
@Component
@Order(20)
public class SkillBootstrapRunner implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(SkillBootstrapRunner.class);

    private final SkillRegistry registry;

    public SkillBootstrapRunner(SkillRegistry registry) {
        this.registry = registry;
    }

    @Override
    public void run(ApplicationArguments args) {
        try {
            var future = registry.reload()
                    .subscribeOn(Schedulers.boundedElastic())
                    .toFuture();
            log.info("Skill bootstrap loaded {} skills", future.get());
        } catch (InterruptedException error) {
            Thread.currentThread().interrupt();
            log.warn("Skill bootstrap interrupted: {}", error.toString());
        } catch (Exception error) {
            log.warn("Skill bootstrap failed: {}", error.toString());
        }
    }
}
