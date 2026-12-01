package com.example.grokbot.bot;

import com.example.grokbot.bot.domain.BotProfile;
import com.example.grokbot.bot.domain.CreateBotCommand;
import java.util.List;
import reactor.core.publisher.Mono;

/** Application service for durable bot identities. */
public interface BotService {

    Mono<BotProfile> create(String userId, CreateBotCommand command);

    Mono<BotProfile> get(String userId, String botId);

    Mono<BotProfile> requireActive(String userId, String botId);

    Mono<List<BotProfile>> list(String userId, int limit, int offset);

    Mono<BotProfile> update(String userId, String botId, BotProfile patch);

    Mono<BotProfile> archive(String userId, String botId);
}
