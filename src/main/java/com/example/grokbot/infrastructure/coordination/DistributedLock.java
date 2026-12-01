package com.example.grokbot.infrastructure.coordination;

import java.time.Duration;
import reactor.core.publisher.Mono;

/** Distributed mutual exclusion used by schedulers, recovery and queue workers. */
public interface DistributedLock {

    Mono<Boolean> tryLock(String key, Duration ttl);

    Mono<Void> unlock(String key);

    /** Execute {@code action} only if the lock is acquired; otherwise return empty. */
    default <T> Mono<T> withLock(String key, Duration ttl, Mono<T> action) {
        return tryLock(key, ttl).flatMap(acquired -> acquired
                ? action.doFinally(signal -> unlock(key).subscribe())
                : Mono.empty());
    }
}
