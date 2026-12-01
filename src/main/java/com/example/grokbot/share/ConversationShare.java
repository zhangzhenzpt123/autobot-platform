package com.example.grokbot.share;

import java.time.Instant;

/** Public read-only share link for one conversation. */
public record ConversationShare(
        String token,
        String conversationId,
        String userId,
        String url,
        Instant createdAt) {
}
