package com.example.grokbot.event.impl;

import com.example.grokbot.event.PlatformEventBus;
import com.example.grokbot.event.domain.PlatformEvent;
import java.util.Set;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.core.publisher.Sinks;

/** In-process fan-out (single pod / tests). Redis Pub-Sub adapter is used in multi-pod mode. */
public class InProcessPlatformEventBus implements PlatformEventBus {

    private final Sinks.Many<TaskScoped> sink = Sinks.many().multicast().onBackpressureBuffer(4096, false);

    private record TaskScoped(String channel, PlatformEvent event) {
    }

    @Override
    public Mono<Void> publish(String channel, PlatformEvent event) {
        return Mono.fromRunnable(() -> sink.tryEmitNext(new TaskScoped(channel, event)));
    }

    @Override
    public Flux<PlatformEvent> subscribe(Set<String> channels) {
        return sink.asFlux()
                .filter(scoped -> channels.contains(scoped.channel()))
                .map(TaskScoped::event);
    }
}
