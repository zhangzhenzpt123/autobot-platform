package com.example.grokbot.event;

import com.example.grokbot.event.domain.PlatformEvent;
import java.util.Set;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

/** Live event fan-out. In-process for a single pod, Redis Pub/Sub for multi-pod. */
public interface PlatformEventBus {

    Mono<Void> publish(String channel, PlatformEvent event);

    Flux<PlatformEvent> subscribe(Set<String> channels);

    static String taskChannel(String taskId) {
        return "task:" + taskId;
    }

    static String userChannel(String userId) {
        return "user:" + userId;
    }
}
