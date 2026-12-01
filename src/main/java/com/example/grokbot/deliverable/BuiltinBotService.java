package com.example.grokbot.deliverable;

import com.example.grokbot.bot.domain.BotProfile;
import java.util.List;
import java.util.Optional;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

/** Ensures the platform's built-in deliverable bots exist for a tenant. */
public interface BuiltinBotService {

    /** Create any missing built-in bots for the tenant and return all of them in catalog order. */
    Flux<BotProfile> ensureBuiltins(String userId);

    /** Resolve the deliverable format owned by a built-in bot. */
    Mono<Optional<DeliverableFormat>> formatForBot(String userId, String botId);

    List<BuiltinBotSpec> specs();
}
