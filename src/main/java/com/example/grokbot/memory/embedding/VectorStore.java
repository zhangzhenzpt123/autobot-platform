package com.example.grokbot.memory.embedding;

import java.util.List;
import java.util.Map;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

/** Vector index port (in-memory cosine for phase 1, Milvus/Redis adapter for production). */
public interface VectorStore {

    Mono<Void> upsert(VectorRecord record);

    Flux<VectorMatch> search(float[] query, int topK, Map<String, Object> filter);

    Mono<Void> deleteByFilter(Map<String, Object> filter);

    Mono<Long> count();

    record VectorRecord(String id, float[] vector, Map<String, Object> metadata) {
        public VectorRecord {
            metadata = metadata == null ? Map.of() : Map.copyOf(metadata);
        }
    }

    record VectorMatch(String id, double score, Map<String, Object> metadata) {
        public VectorMatch {
            metadata = metadata == null ? Map.of() : Map.copyOf(metadata);
        }
    }
}
