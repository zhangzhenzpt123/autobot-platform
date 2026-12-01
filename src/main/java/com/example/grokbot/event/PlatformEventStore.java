package com.example.grokbot.event;

import com.example.grokbot.event.domain.PlatformEvent;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

/** Persistent event log used for SSE replay and audit. */
public interface PlatformEventStore {

    Mono<PlatformEvent> append(PlatformEvent event);

    Flux<PlatformEvent> readAfterTaskSequence(String taskId, long afterSequence, int limit);

    Flux<PlatformEvent> readAfterGlobalSequence(long afterSequence, int limit);

    Mono<Long> latestTaskSequence(String taskId);

    Mono<Long> latestGlobalSequence();
}
