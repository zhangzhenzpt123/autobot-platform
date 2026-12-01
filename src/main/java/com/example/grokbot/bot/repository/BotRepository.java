package com.example.grokbot.bot.repository;

import com.example.grokbot.bot.domain.BotProfile;
import java.util.List;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

/** Tenant scoped persistence port for bots. */
public interface BotRepository {

    Mono<BotProfile> save(BotProfile bot);

    Mono<BotProfile> findById(String userId, String botId);

    Flux<BotProfile> findByUser(String userId, int limit, int offset);

    Mono<Long> countByUser(String userId);

    Mono<Boolean> archive(String userId, String botId, java.time.Instant now);
}
