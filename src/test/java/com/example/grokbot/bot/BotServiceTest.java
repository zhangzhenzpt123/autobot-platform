package com.example.grokbot.bot;

import static org.assertj.core.api.Assertions.assertThat;

import com.example.grokbot.bot.domain.BotProfile;
import com.example.grokbot.bot.domain.CreateBotCommand;
import com.example.grokbot.bot.repository.BotRepositoryAdapter;
import com.example.grokbot.bot.service.BotServiceImpl;
import com.example.grokbot.common.enums.BotStatus;
import com.example.grokbot.common.error.InvalidRequestException;
import com.example.grokbot.common.error.NotFoundException;
import com.example.grokbot.infrastructure.persistence.InMemoryDocumentStore;
import java.time.Clock;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import reactor.test.StepVerifier;

class BotServiceTest {

    private BotService service;

    @BeforeEach
    void setUp() {
        service = new BotServiceImpl(new BotRepositoryAdapter(new InMemoryDocumentStore()), Clock.systemUTC());
    }

    @Test
    void createsTenantScopedBots() {
        StepVerifier.create(service.create("u1", new CreateBotCommand("Researcher", "research", null,
                                null, null, List.of("weekly-account-health"), List.of("http.fetch"), Map.of()))
                        .flatMap(bot -> service.get("u1", bot.botId())))
                .assertNext(bot -> {
                    assertThat(bot.name()).isEqualTo("Researcher");
                    assertThat(bot.status()).isEqualTo(BotStatus.ACTIVE);
                    assertThat(bot.skillIds()).containsExactly("weekly-account-health");
                })
                .verifyComplete();

        StepVerifier.create(service.list("u2", 10, 0)).expectNext(List.of()).verifyComplete();
    }

    @Test
    void rejectsUnknownOrForeignBots() {
        StepVerifier.create(service.get("u1", "missing"))
                .expectErrorSatisfies(error -> assertThat(error).isInstanceOf(NotFoundException.class))
                .verify();
    }

    @Test
    void validatesNameAndArchives() {
        StepVerifier.create(service.create("u1", new CreateBotCommand(" ", "role", null, null, null,
                        null, null, null)))
                .expectErrorSatisfies(error -> assertThat(error).isInstanceOf(InvalidRequestException.class))
                .verify();

        StepVerifier.create(service.create("u1", new CreateBotCommand("Bot", "role", null, null, null,
                                null, null, null))
                        .flatMap(bot -> service.archive("u1", bot.botId())))
                .assertNext(bot -> assertThat(bot.status()).isEqualTo(BotStatus.ARCHIVED))
                .verifyComplete();
    }
}
