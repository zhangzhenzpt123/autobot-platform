package com.example.grokbot.context;

import reactor.core.publisher.Mono;

/**
 * Rolling summary of a conversation. Raw messages stay append-only; this service only compresses
 * the history that falls out of the verbatim window and keeps the user's hard constraints pinned.
 */
public interface ConversationSummaryService {

    /** Latest persisted summary, or empty when the conversation is still short. */
    Mono<ConversationSummary> latest(String userId, String botId, String conversationId);

    /**
     * Rebuilds the summary when enough new messages accumulated. Returns the existing summary (or
     * empty) when no refresh is due, so callers can await it in tests.
     */
    Mono<ConversationSummary> refresh(String userId, String botId, String conversationId);

    /** Fire-and-forget refresh used by the chat write path; never blocks the SSE/HTTP response. */
    void refreshAsync(String userId, String botId, String conversationId);
}
