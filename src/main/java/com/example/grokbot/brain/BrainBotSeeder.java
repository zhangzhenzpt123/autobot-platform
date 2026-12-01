package com.example.grokbot.brain;

import com.example.grokbot.infrastructure.config.AutoBotProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;

/** Seeds the Brain Bot for the default user on startup (other tenants lazy-create it). */
@Component
public class BrainBotSeeder implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(BrainBotSeeder.class);

    private final BrainBotService brainBotService;
    private final AutoBotProperties properties;

    public BrainBotSeeder(BrainBotService brainBotService, AutoBotProperties properties) {
        this.brainBotService = brainBotService;
        this.properties = properties;
    }

    @Override
    public void run(ApplicationArguments args) {
        String userId = properties.getSecurity().getDefaultUserId();
        brainBotService.ensureBrainBot(userId)
                .subscribe(bot -> log.info("Brain Bot ready for user {}: {}", userId, bot.name()),
                        error -> log.warn("Unable to seed Brain Bot: {}", error.toString()));
    }
}
