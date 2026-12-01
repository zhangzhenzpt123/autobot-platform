package com.example.grokbot.infrastructure.persistence;

import static org.assertj.core.api.Assertions.assertThat;

import com.example.grokbot.common.util.Ids;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;

class InMemoryDocumentStoreTest {

    record Doc(String id, String userId, String status, int attempts, Instant createdAt) {
    }

    record SeqDoc(String id, long sequence) {
    }

    private final InMemoryDocumentStore store = new InMemoryDocumentStore();

    @Test
    void savesAndFindsById() {
        Doc doc = new Doc("d1", "u1", "QUEUED", 0, Instant.now());
        StepVerifier.create(store.save("test", "d1", doc)
                        .then(store.findById("test", "d1", Doc.class)))
                .assertNext(found -> assertThat(found).hasValueSatisfying(value -> {
                    assertThat(value.userId()).isEqualTo("u1");
                    assertThat(value.status()).isEqualTo("QUEUED");
                }))
                .verifyComplete();
    }

    @Test
    void filtersSortsAndPages() {
        Instant base = Instant.parse("2026-01-01T00:00:00Z");
        for (int i = 1; i <= 5; i++) {
            store.save("test", "d" + i, new Doc("d" + i, i % 2 == 0 ? "u2" : "u1", "QUEUED", 0, base.plusSeconds(i))).block();
        }
        StepVerifier.create(store.find("test", Map.of("userId", "u1"), Map.of("createdAt", -1), 2, 0, Doc.class))
                .assertNext(doc -> assertThat(doc.id()).isEqualTo("d5"))
                .assertNext(doc -> assertThat(doc.id()).isEqualTo("d3"))
                .verifyComplete();
        StepVerifier.create(store.count("test", Map.of("userId", "u2"))).expectNext(2L).verifyComplete();
    }

    @Test
    void supportsConditionalUpdatesAsCas() {
        store.save("tasks", "t1", new Doc("t1", "u1", "QUEUED", 0, Instant.now())).block();
        Map<String, Object> filter = Map.of("_id", "t1", "status", "QUEUED");
        Map<String, Object> update = Map.of("$set", Map.of("status", "RUNNING"), "$inc", Map.of("attempts", 1));
        AtomicInteger wins = new AtomicInteger();
        Flux.range(0, 10)
                .flatMap(i -> store.updateFirst("tasks", filter, update))
                .doOnNext(won -> {
                    if (won) {
                        wins.incrementAndGet();
                    }
                })
                .blockLast();
        assertThat(wins.get()).isEqualTo(1);
        StepVerifier.create(store.findById("tasks", "t1", Doc.class))
                .assertNext(found -> assertThat(found).hasValueSatisfying(doc -> {
                    assertThat(doc.status()).isEqualTo("RUNNING");
                    assertThat(doc.attempts()).isEqualTo(1);
                }))
                .verifyComplete();
    }

    @Test
    void supportsInAndGtFiltersAndDelete() {
        Instant base = Instant.parse("2026-01-01T00:00:00Z");
        for (int i = 1; i <= 3; i++) {
            store.save("test", "d" + i, new Doc("d" + i, "u1", "S" + i, 0, base.plusSeconds(i))).block();
        }
        StepVerifier.create(store.find("test",
                        Map.of("status", Map.of("$in", List.of("S1", "S3")), "createdAt", Map.of("$gt", base.plusSeconds(1))),
                        Map.of("createdAt", 1), 10, 0, Doc.class))
                .assertNext(doc -> assertThat(doc.id()).isEqualTo("d3"))
                .verifyComplete();
        StepVerifier.create(store.delete("test", Map.of("status", "S1"))).expectNext(1L).verifyComplete();
        StepVerifier.create(store.count("test", Map.of())).expectNext(2L).verifyComplete();
    }

    @Test
    void sortsNumericFieldsNumerically() {
        for (long sequence : List.of(2L, 10L, 1000L, 1L)) {
            store.save("events", "e" + sequence, new SeqDoc("e" + sequence, sequence)).block();
        }
        StepVerifier.create(store.find("events", Map.of(), Map.of("sequence", 1), 10, 0,
                        SeqDoc.class))
                .assertNext(doc -> assertThat(doc.sequence()).isEqualTo(1L))
                .assertNext(doc -> assertThat(doc.sequence()).isEqualTo(2L))
                .assertNext(doc -> assertThat(doc.sequence()).isEqualTo(10L))
                .assertNext(doc -> assertThat(doc.sequence()).isEqualTo(1000L))
                .verifyComplete();
    }

    @Test
    void assignsMonotonicSequences() {
        Mono<Long> sequence = store.nextSequence("events")
                .flatMap(first -> store.nextSequence("events").map(second -> first * 100 + second));
        StepVerifier.create(sequence).expectNext(102L).verifyComplete();
    }

    @Test
    void missingDocumentReturnsEmpty() {
        StepVerifier.create(store.findById("nope", "x", Doc.class))
                .assertNext(found -> assertThat(found).isEmpty())
                .verifyComplete();
    }
}
