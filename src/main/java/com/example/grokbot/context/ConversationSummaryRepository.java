package com.example.grokbot.context;

import reactor.core.publisher.Mono;

/** Persistence port of rolling conversation summaries. */
public interface ConversationSummaryRepository {

    Mono<ConversationSummary> save(ConversationSummary summary);

    /** Latest summary of one (user, bot, conversation) scope. */
    Mono<ConversationSummary> findLatest(String userId, String botId, String conversationId);
}
