package com.example.grokbot.event.impl;

import com.example.grokbot.common.persistence.Collections;
import com.example.grokbot.event.PlatformEventStore;
import com.example.grokbot.event.domain.PlatformEvent;
import com.example.grokbot.infrastructure.persistence.DocumentStore;
import java.util.Map;
import java.util.Optional;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

/** Persists the ordered event log used for SSE replay and audit. */
@Component
public class DocumentPlatformEventStore implements PlatformEventStore {

    private static final String COLLECTION = Collections.PLATFORM_EVENTS;
    private final DocumentStore documents;

    public DocumentPlatformEventStore(DocumentStore documents) {
        this.documents = documents;
    }

    @Override
    public Mono<PlatformEvent> append(PlatformEvent event) {
        return documents.nextSequence("platform_events")
                .flatMap(sequence -> {
                    PlatformEvent sequenced = event.withSequence(sequence);
                    return documents.save(COLLECTION, event.eventId(), sequenced).thenReturn(sequenced);
                });
    }

    @Override
    public Flux<PlatformEvent> readAfterTaskSequence(String taskId, long afterSequence, int limit) {
        Map<String, Object> filter = Map.of("taskId", taskId, "sequence", Map.of("$gt", afterSequence));
        return documents.find(COLLECTION, filter, Map.of("sequence", 1), limit, 0, PlatformEvent.class);
    }

    @Override
    public Flux<PlatformEvent> readAfterGlobalSequence(long afterSequence, int limit) {
        return documents.find(COLLECTION, Map.of("sequence", Map.of("$gt", afterSequence)),
                Map.of("sequence", 1), limit, 0, PlatformEvent.class);
    }

    @Override
    public Mono<Long> latestTaskSequence(String taskId) {
        return documents.find(COLLECTION, Map.of("taskId", taskId), Map.of("sequence", -1),
                1, 0, PlatformEvent.class)
                .next()
                .map(PlatformEvent::sequence)
                .defaultIfEmpty(0L);
    }

    @Override
    public Mono<Long> latestGlobalSequence() {
        return documents.find(COLLECTION, Map.of(), Map.of("sequence", -1), 1, 0, PlatformEvent.class)
                .next()
                .map(PlatformEvent::sequence)
                .defaultIfEmpty(0L);
    }
}
