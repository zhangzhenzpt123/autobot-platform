package com.example.grokbot.event.impl;

import com.example.grokbot.common.enums.PlatformEventType;
import com.example.grokbot.common.util.Ids;
import com.example.grokbot.event.PlatformEventBus;
import com.example.grokbot.event.PlatformEventService;
import com.example.grokbot.event.PlatformEventStore;
import com.example.grokbot.event.domain.PlatformEvent;
import java.time.Clock;
import java.time.Instant;
import java.util.Map;
import java.util.Set;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.core.publisher.Sinks;

/**
 * Persists every event, fans it out live, and mirrors it as a Spring application event so module
 * listeners (chat replies, memory extraction, routine completion) can react without coupling.
 */
@Service
public class PlatformEventServiceImpl implements PlatformEventService {

    private static final Set<PlatformEventType> TERMINAL_TYPES = Set.of(
            PlatformEventType.TASK_COMPLETED, PlatformEventType.TASK_FAILED,
            PlatformEventType.TASK_CANCELLED);

    private final PlatformEventStore store;
    private final PlatformEventBus bus;
    private final ApplicationEventPublisher springEvents;
    private final Clock clock;

    public PlatformEventServiceImpl(PlatformEventStore store, PlatformEventBus bus,
            ApplicationEventPublisher springEvents, Clock clock) {
        this.store = store;
        this.bus = bus;
        this.springEvents = springEvents;
        this.clock = clock;
    }

    @Override
    public Mono<PlatformEvent> publish(PlatformEvent event) {
        return store.append(event)
                .flatMap(sequenced -> bus.publish(PlatformEventBus.taskChannel(sequenced.taskId()), sequenced)
                        .then(bus.publish(PlatformEventBus.userChannel(sequenced.userId()), sequenced))
                        .thenReturn(sequenced))
                .doOnNext(sequenced -> {
                    try {
                        springEvents.publishEvent(sequenced);
                    } catch (RuntimeException ignored) {
                        // listeners must never break the event pipeline
                    }
                });
    }

    @Override
    public Mono<PlatformEvent> emit(String userId, String botId, String taskId, String runId,
            String agentId, String parentAgentId, PlatformEventType type, Map<String, Object> payload) {
        PlatformEvent event = new PlatformEvent(Ids.eventId(), 0L, userId, botId, taskId, runId,
                agentId, parentAgentId, type, payload, Instant.now(clock));
        return publish(event);
    }

    @Override
    public Flux<PlatformEvent> streamTask(String taskId, String lastEventId) {
        long after = parseSequence(lastEventId);
        Sinks.Many<PlatformEvent> buffer = Sinks.many().replay().limit(512);
        var subscription = bus.subscribe(Set.of(PlatformEventBus.taskChannel(taskId)))
                .subscribe(buffer::tryEmitNext);
        Flux<PlatformEvent> live = buffer.asFlux()
                .filter(event -> event.sequence() > after)
                .takeUntil(event -> TERMINAL_TYPES.contains(event.eventType()));
        return Flux.defer(() -> store.readAfterTaskSequence(taskId, after, 1000)
                        .concatWith(live)
                        .distinct(PlatformEvent::sequence))
                .doFinally(signal -> subscription.dispose());
    }

    @Override
    public Flux<PlatformEvent> streamUser(String userId, String lastEventId) {
        long after = parseSequence(lastEventId);
        Sinks.Many<PlatformEvent> buffer = Sinks.many().replay().limit(512);
        var subscription = bus.subscribe(Set.of(PlatformEventBus.userChannel(userId)))
                .subscribe(buffer::tryEmitNext);
        return Flux.defer(() -> store.readAfterGlobalSequence(after, 1000)
                        .filter(event -> userId.equals(event.userId()))
                        .concatWith(buffer.asFlux().filter(event -> event.sequence() > after))
                        .distinct(PlatformEvent::sequence))
                .doFinally(signal -> subscription.dispose());
    }

    private long parseSequence(String lastEventId) {
        if (lastEventId == null || lastEventId.isBlank()) {
            return 0L;
        }
        try {
            return Long.parseLong(lastEventId.trim());
        } catch (NumberFormatException ignored) {
            return 0L;
        }
    }
}
