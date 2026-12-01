package com.example.grokbot.event;

import static org.assertj.core.api.Assertions.assertThat;

import com.example.grokbot.common.enums.PlatformEventType;
import com.example.grokbot.event.domain.PlatformEvent;
import com.example.grokbot.event.impl.DocumentPlatformEventStore;
import com.example.grokbot.event.impl.InProcessPlatformEventBus;
import com.example.grokbot.event.impl.PlatformEventServiceImpl;
import com.example.grokbot.infrastructure.persistence.InMemoryDocumentStore;
import java.time.Clock;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.context.ApplicationEventPublisher;
import reactor.core.publisher.Flux;
import reactor.test.StepVerifier;

class PlatformEventServiceTest {

    private PlatformEventServiceImpl service;

    @BeforeEach
    void setUp() {
        InMemoryDocumentStore store = new InMemoryDocumentStore();
        ApplicationEventPublisher publisher = event -> {
        };
        service = new PlatformEventServiceImpl(new DocumentPlatformEventStore(store),
                new InProcessPlatformEventBus(), publisher, Clock.systemUTC());
    }

    private PlatformEvent event(String taskId, PlatformEventType type) {
        return new PlatformEvent("evt-" + taskId + "-" + type, 0, "u1", "b1", taskId, "r1", "a1",
                null, type, Map.of("k", "v"), java.time.Instant.now());
    }

    @Test
    void assignsGlobalSequencesWhenPersisting() {
        StepVerifier.create(service.publish(event("t1", PlatformEventType.TASK_CREATED))
                        .flatMap(first -> service.publish(event("t1", PlatformEventType.TASK_STARTED))
                                .map(second -> List.of(first.sequence(), second.sequence()))))
                .assertNext(sequences -> assertThat(sequences).containsExactly(1L, 2L))
                .verifyComplete();
    }

    @Test
    void streamsPersistedHistoryAfterLastEventId() {
        service.publish(event("t1", PlatformEventType.TASK_CREATED)).block();
        service.publish(event("t1", PlatformEventType.TASK_STARTED)).block();
        service.publish(event("t1", PlatformEventType.TASK_COMPLETED)).block();

        StepVerifier.create(service.streamTask("t1", "1"))
                .assertNext(e -> assertThat(e.eventType()).isEqualTo(PlatformEventType.TASK_STARTED))
                .assertNext(e -> assertThat(e.eventType()).isEqualTo(PlatformEventType.TASK_COMPLETED))
                .verifyComplete();
    }

    @Test
    void streamsLiveEventsForSubscribers() {
        Flux<PlatformEvent> stream = service.streamTask("t2", null);
        StepVerifier.create(stream)
                .then(() -> service.publish(event("t2", PlatformEventType.TASK_STARTED)).block())
                .assertNext(e -> assertThat(e.sequence()).isEqualTo(1))
                .then(() -> service.publish(event("t2", PlatformEventType.TASK_COMPLETED)).block())
                .assertNext(e -> assertThat(e.eventType()).isEqualTo(PlatformEventType.TASK_COMPLETED))
                .verifyComplete();
    }

    @Test
    void terminalEventClosesTheStream() {
        service.publish(event("t3", PlatformEventType.TASK_FAILED)).block();
        StepVerifier.create(service.streamTask("t3", null))
                .assertNext(e -> assertThat(e.eventType()).isEqualTo(PlatformEventType.TASK_FAILED))
                .verifyComplete();
    }
}
