package com.example.grokbot.memory;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.example.grokbot.memory.embedding.InMemoryVectorStore;
import com.example.grokbot.memory.embedding.VectorStore;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import reactor.test.StepVerifier;

class InMemoryVectorStoreTest {

    @Test
    void searchRanksByCosineAndFiltersMetadata() {
        InMemoryVectorStore store = new InMemoryVectorStore();
        StepVerifier.create(store.upsert(new VectorStore.VectorRecord("a", new float[] {1f, 0f, 0f},
                Map.of("userId", "u1", "botId", "b1")))).verifyComplete();
        StepVerifier.create(store.upsert(new VectorStore.VectorRecord("b", new float[] {0.8f, 0.6f, 0f},
                Map.of("userId", "u1", "botId", "b1")))).verifyComplete();
        StepVerifier.create(store.upsert(new VectorStore.VectorRecord("c", new float[] {1f, 0f, 0f},
                Map.of("userId", "u2", "botId", "b2")))).verifyComplete();

        StepVerifier.create(store.search(new float[] {1f, 0f, 0f}, 2, Map.of("userId", "u1"))
                        .map(VectorStore.VectorMatch::id).collectList())
                .assertNext(ids -> {
                    assertEquals(List.of("a", "b"), ids);
                })
                .verifyComplete();

        StepVerifier.create(store.search(new float[] {1f, 0f, 0f}, 5, Map.of()))
                .assertNext(match -> {
                    assertEquals("a", match.id());
                    assertEquals(1.0, match.score(), 1e-6);
                })
                .thenCancel()
                .verify();
    }

    @Test
    void deleteByFilterAndCountWork() {
        InMemoryVectorStore store = new InMemoryVectorStore();
        StepVerifier.create(store.upsert(new VectorStore.VectorRecord("a", new float[] {1f},
                Map.of("userId", "u1")))).verifyComplete();
        StepVerifier.create(store.upsert(new VectorStore.VectorRecord("b", new float[] {1f},
                Map.of("userId", "u2")))).verifyComplete();
        StepVerifier.create(store.count()).expectNext(2L).verifyComplete();
        StepVerifier.create(store.deleteByFilter(Map.of("userId", "u1"))).verifyComplete();
        StepVerifier.create(store.count()).expectNext(1L).verifyComplete();
        StepVerifier.create(store.search(new float[] {1f}, 10, Map.of("userId", "u1")))
                .verifyComplete();
    }

    @Test
    void zeroVectorsScoreZero() {
        InMemoryVectorStore store = new InMemoryVectorStore();
        StepVerifier.create(store.upsert(new VectorStore.VectorRecord("a", new float[] {0f, 0f},
                Map.of()))).verifyComplete();
        StepVerifier.create(store.search(new float[] {1f, 0f}, 5, Map.of()))
                .assertNext(match -> assertEquals(0.0, match.score(), 1e-9))
                .verifyComplete();
        assertTrue(store.size() == 1);
    }
}
