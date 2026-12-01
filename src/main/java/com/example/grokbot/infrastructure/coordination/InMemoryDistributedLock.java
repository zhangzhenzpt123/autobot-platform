package com.example.grokbot.infrastructure.coordination;

import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.ConcurrentHashMap;
import reactor.core.publisher.Mono;

/** Single node lock. Correct for phase 1 and for tests; use Redis in multi-pod deployments. */
public class InMemoryDistributedLock implements DistributedLock {

    private record Holder(String owner, Instant expiresAt) {
    }

    private final ConcurrentHashMap<String, Holder> locks = new ConcurrentHashMap<>();

    @Override
    public Mono<Boolean> tryLock(String key, Duration ttl) {
        return Mono.fromSupplier(() -> {
            Instant now = Instant.now();
            String owner = java.util.UUID.randomUUID().toString();
            Holder candidate = new Holder(owner, now.plus(ttl));
            boolean[] acquired = {false};
            locks.compute(key, (k, current) -> {
                if (current == null || current.expiresAt().isBefore(now)) {
                    acquired[0] = true;
                    return candidate;
                }
                return current;
            });
            return acquired[0];
        });
    }

    @Override
    public Mono<Void> unlock(String key) {
        return Mono.fromRunnable(() -> locks.remove(key));
    }
}
