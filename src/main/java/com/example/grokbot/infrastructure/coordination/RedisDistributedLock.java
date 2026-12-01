package com.example.grokbot.infrastructure.coordination;

import java.time.Duration;
import java.util.concurrent.TimeUnit;
import org.redisson.api.RLock;
import org.redisson.api.RedissonClient;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;

/** Redisson based lock for multi-pod deployments (grokbot.coordination.mode=redis). */
public class RedisDistributedLock implements DistributedLock {

    private final RedissonClient redisson;

    public RedisDistributedLock(RedissonClient redisson) {
        this.redisson = redisson;
    }

    @Override
    public Mono<Boolean> tryLock(String key, Duration ttl) {
        return Mono.fromCallable(() -> {
            RLock lock = redisson.getLock("grokbot:lock:" + key);
            return lock.tryLock(0, ttl.toMillis(), TimeUnit.MILLISECONDS);
        }).subscribeOn(Schedulers.boundedElastic()).onErrorReturn(false);
    }

    @Override
    public Mono<Void> unlock(String key) {
        return Mono.fromRunnable(() -> {
            RLock lock = redisson.getLock("grokbot:lock:" + key);
            if (lock.isHeldByCurrentThread()) {
                lock.unlock();
            }
        }).subscribeOn(Schedulers.boundedElastic()).then();
    }
}
