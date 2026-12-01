package com.example.grokbot.bot.repository;

import com.example.grokbot.bot.domain.BotProfile;
import com.example.grokbot.common.persistence.Collections;
import com.example.grokbot.infrastructure.persistence.DocumentStore;
import java.time.Instant;
import java.util.Map;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

/** DocumentStore backed bot repository (works with both in-memory and MongoDB adapters). */
@Component
public class BotRepositoryAdapter implements BotRepository {

    private final DocumentStore documents;

    public BotRepositoryAdapter(DocumentStore documents) {
        this.documents = documents;
    }

    @Override
    public Mono<BotProfile> save(BotProfile bot) {
        return documents.save(Collections.BOTS, bot.botId(), bot);
    }

    @Override
    public Mono<BotProfile> findById(String userId, String botId) {
        return documents.findById(Collections.BOTS, botId, BotProfile.class)
                .filter(optional -> optional.isPresent())
                .map(java.util.Optional::get)
                .filter(bot -> bot.userId().equals(userId));
    }

    @Override
    public Flux<BotProfile> findByUser(String userId, int limit, int offset) {
        return documents.find(Collections.BOTS, Map.of("userId", userId), Map.of("createdAt", -1),
                limit, offset, BotProfile.class);
    }

    @Override
    public Mono<Long> countByUser(String userId) {
        return documents.count(Collections.BOTS, Map.of("userId", userId));
    }

    @Override
    public Mono<Boolean> archive(String userId, String botId, Instant now) {
        return documents.updateFirst(Collections.BOTS, Map.of("_id", botId, "userId", userId),
                Map.of("$set", Map.of("status", "ARCHIVED", "updatedAt", now.toString())));
    }
}
