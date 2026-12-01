package com.example.grokbot.infrastructure.coordination;

import org.redisson.Redisson;
import org.redisson.api.RedissonClient;
import org.redisson.config.Config;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import reactor.core.publisher.Mono;

/** In-memory coordination for phase 1; Redis/Redisson for multi-pod phase 2+. */
@Configuration
public class CoordinationConfiguration {

    @Bean
    @ConditionalOnProperty(prefix = "grokbot.coordination", name = "mode", havingValue = "memory", matchIfMissing = true)
    public DistributedLock inMemoryDistributedLock() {
        return new InMemoryDistributedLock();
    }

    @Bean(destroyMethod = "shutdown")
    @ConditionalOnProperty(prefix = "grokbot.coordination", name = "mode", havingValue = "redis")
    public RedissonClient redissonClient(
            @Value("${spring.data.redis.host:localhost}") String host,
            @Value("${spring.data.redis.port:6379}") int port,
            @Value("${spring.data.redis.password:}") String password) {
        Config config = new Config();
        config.useSingleServer()
                .setAddress("redis://" + host + ":" + port)
                .setPassword(password == null || password.isBlank() ? null : password);
        return Redisson.create(config);
    }

    @Bean
    @ConditionalOnProperty(prefix = "grokbot.coordination", name = "mode", havingValue = "redis")
    public DistributedLock redisDistributedLock(RedissonClient redissonClient) {
        return new RedisDistributedLock(redissonClient);
    }

    /** No-op safety bean: queue/worker components may depend on a lock optionally. */
    @Bean
    public Mono<Void> coordinationReadyMarker() {
        return Mono.empty();
    }
}
