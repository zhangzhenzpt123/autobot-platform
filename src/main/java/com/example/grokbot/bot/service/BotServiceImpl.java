package com.example.grokbot.bot.service;

import com.example.grokbot.bot.BotService;
import com.example.grokbot.bot.domain.BotProfile;
import com.example.grokbot.bot.domain.CreateBotCommand;
import com.example.grokbot.bot.repository.BotRepository;
import com.example.grokbot.common.enums.BotStatus;
import com.example.grokbot.common.error.InvalidRequestException;
import com.example.grokbot.common.error.NotFoundException;
import com.example.grokbot.common.util.Ids;
import com.example.grokbot.common.util.Texts;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Mono;

/** Default bot application service. */
@Service
public class BotServiceImpl implements BotService {

    private final BotRepository repository;
    private final Clock clock;

    public BotServiceImpl(BotRepository repository, Clock clock) {
        this.repository = repository;
        this.clock = clock;
    }

    @Override
    public Mono<BotProfile> create(String userId, CreateBotCommand command) {
        return Mono.defer(() -> {
            if (Texts.isBlank(command.name())) {
                return Mono.error(new InvalidRequestException("Bot name is required"));
            }
            Instant now = Instant.now(clock);
            BotProfile bot = new BotProfile(
                    Ids.newId("bot"),
                    userId,
                    command.name().trim(),
                    command.role() == null ? "assistant" : command.role(),
                    command.description() == null ? "" : command.description(),
                    command.systemPrompt() == null
                            ? "You are " + command.name() + ", a durable agent that works autonomously."
                            : command.systemPrompt(),
                    command.modelId(),
                    BotStatus.ACTIVE,
                    command.skillIds(),
                    command.toolIds(),
                    command.config(),
                    now,
                    now);
            return repository.save(bot);
        });
    }

    @Override
    public Mono<BotProfile> get(String userId, String botId) {
        return repository.findById(userId, botId)
                .switchIfEmpty(Mono.error(new NotFoundException("bot", botId)));
    }

    @Override
    public Mono<BotProfile> requireActive(String userId, String botId) {
        return get(userId, botId)
                .flatMap(bot -> bot.status() == BotStatus.ACTIVE
                        ? Mono.just(bot)
                        : Mono.error(new InvalidRequestException("Bot is not active: " + botId)));
    }

    @Override
    public Mono<List<BotProfile>> list(String userId, int limit, int offset) {
        return repository.findByUser(userId, limit, offset).collectList();
    }

    @Override
    public Mono<BotProfile> update(String userId, String botId, BotProfile patch) {
        return get(userId, botId)
                .flatMap(existing -> repository.save(existing.updated(patch, Instant.now(clock))));
    }

    @Override
    public Mono<BotProfile> archive(String userId, String botId) {
        return get(userId, botId)
                .flatMap(existing -> repository.archive(userId, botId, Instant.now(clock))
                        .then(repository.findById(userId, botId)))
                .switchIfEmpty(Mono.error(new NotFoundException("bot", botId)));
    }
}
