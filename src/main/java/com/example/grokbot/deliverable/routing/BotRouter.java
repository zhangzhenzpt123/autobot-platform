package com.example.grokbot.deliverable.routing;

import reactor.core.publisher.Mono;

/**
 * Chooses the most suitable built-in deliverable bot for a user request when the caller did not
 * select a specific bot. Explicit bot/format selections always win; otherwise keyword analysis is
 * used, with an optional model-based classification for ambiguous requests.
 */
public interface BotRouter {

    Mono<BotRouteResult> route(String userId, String prompt, String explicitFormat,
            String explicitBotId);
}
