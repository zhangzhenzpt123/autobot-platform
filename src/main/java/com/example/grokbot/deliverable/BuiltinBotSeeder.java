package com.example.grokbot.deliverable;

import com.example.grokbot.infrastructure.config.AutoBotProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;

/** Seeds the built-in deliverable bots for the default user on startup (other tenants lazy-seed). */
@Component
public class BuiltinBotSeeder implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(BuiltinBotSeeder.class);

    private final BuiltinBotService builtinBotService;
    private final AutoBotProperties properties;

    public BuiltinBotSeeder(BuiltinBotService builtinBotService, AutoBotProperties properties) {
        this.builtinBotService = builtinBotService;
        this.properties = properties;
    }

    @Override
    public void run(ApplicationArguments args) {
        String userId = properties.getSecurity().getDefaultUserId();
        builtinBotService.ensureBuiltins(userId)
                .collectList()
                .subscribe(bots -> log.info("Built-in deliverable bots ready for user {}: {}",
                                userId, bots.size()),
                        error -> log.warn("Unable to seed built-in deliverable bots: {}",
                                error.toString()));
    }
}
