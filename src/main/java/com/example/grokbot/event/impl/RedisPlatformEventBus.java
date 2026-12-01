package com.example.grokbot.event.impl;

import com.example.grokbot.common.util.JsonUtils;
import com.example.grokbot.event.PlatformEventBus;
import com.example.grokbot.event.domain.PlatformEvent;
import java.util.Set;
import org.springframework.data.redis.connection.ReactiveRedisConnectionFactory;
import org.springframework.data.redis.core.ReactiveStringRedisTemplate;
import org.springframework.data.redis.listener.ChannelTopic;
import org.springframework.data.redis.listener.ReactiveRedisMessageListenerContainer;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

/**
 * Redis Pub/Sub event fan-out for multi-pod deployments. Events are still persisted in the
 * platform_events collection by {@code PlatformEventService}; this bus only carries live fan-out.
 */
public class RedisPlatformEventBus implements PlatformEventBus {

    private final ReactiveStringRedisTemplate redis;
    private final ReactiveRedisMessageListenerContainer listener;

    public RedisPlatformEventBus(ReactiveStringRedisTemplate redis,
            ReactiveRedisMessageListenerContainer listener) {
        this.redis = redis;
        this.listener = listener;
    }

    @Override
    public Mono<Void> publish(String channel, PlatformEvent event) {
        return redis.convertAndSend(channel, JsonUtils.write(event)).then();
    }

    @Override
    public Flux<PlatformEvent> subscribe(Set<String> channels) {
        if (channels.isEmpty()) {
            return Flux.empty();
        }
        ChannelTopic[] topics = channels.stream().map(ChannelTopic::of).toArray(ChannelTopic[]::new);
        return listener.receive(topics)
                .map(message -> JsonUtils.convert(JsonUtils.read(message.getMessage()), PlatformEvent.class));
    }

    /** Declared so the listener container starts eagerly when Redis coordination is enabled. */
    public static ReactiveRedisMessageListenerContainer listenerContainer(
            ReactiveRedisConnectionFactory connectionFactory) {
        return new ReactiveRedisMessageListenerContainer(connectionFactory);
    }
}
