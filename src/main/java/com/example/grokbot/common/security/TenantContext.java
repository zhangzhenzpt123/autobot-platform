package com.example.grokbot.common.security;

import reactor.core.publisher.Mono;
import reactor.util.context.Context;

/** Reactor context based tenant propagation. Never trust tenant ids supplied in prompts. */
public final class TenantContext {

    public static final String USER_CONTEXT_KEY = "grokbot.userId";

    private TenantContext() {
    }

    public static Mono<String> userId() {
        return Mono.deferContextual(ctx -> {
            if (ctx.hasKey(USER_CONTEXT_KEY)) {
                return Mono.just(ctx.get(USER_CONTEXT_KEY));
            }
            return Mono.error(new IllegalStateException("No tenant in reactive context"));
        });
    }

    public static Context put(Context context, String userId) {
        return context.put(USER_CONTEXT_KEY, userId);
    }
}
