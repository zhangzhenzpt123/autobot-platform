package com.example.grokbot.event;

import com.example.grokbot.event.impl.InProcessPlatformEventBus;
import com.example.grokbot.event.impl.RedisPlatformEventBus;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.connection.ReactiveRedisConnectionFactory;
import org.springframework.data.redis.core.ReactiveStringRedisTemplate;
import org.springframework.data.redis.listener.ReactiveRedisMessageListenerContainer;

/** Selects the live event bus adapter (in-process single pod vs Redis Pub/Sub multi-pod). */
@Configuration
public class EventBusConfiguration {

    @Bean
    @ConditionalOnProperty(prefix = "grokbot.coordination", name = "mode", havingValue = "memory",
            matchIfMissing = true)
    public PlatformEventBus inProcessPlatformEventBus() {
        return new InProcessPlatformEventBus();
    }

    @Bean(destroyMethod = "destroy")
    @ConditionalOnProperty(prefix = "grokbot.coordination", name = "mode", havingValue = "redis")
    public ReactiveRedisMessageListenerContainer redisMessageListenerContainer(
            ReactiveRedisConnectionFactory connectionFactory) {
        return new ReactiveRedisMessageListenerContainer(connectionFactory);
    }

    @Bean
    @ConditionalOnProperty(prefix = "grokbot.coordination", name = "mode", havingValue = "redis")
    public PlatformEventBus redisPlatformEventBus(ReactiveStringRedisTemplate redis,
            ReactiveRedisMessageListenerContainer listener) {
        return new RedisPlatformEventBus(redis, listener);
    }
}
