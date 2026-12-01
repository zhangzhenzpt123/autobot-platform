package com.example.grokbot.memory;

import java.util.Map;
import reactor.core.publisher.Mono;

/**
 * Asynchronous memory extraction. Never on the SSE critical path: the event is persisted, a
 * worker extracts/embeds/persists later.
 */
public interface MemoryExtractionService {

    Mono<Void> submit(MemoryExtractionRequest request);

    /** Process pending jobs (also driven by a scheduled worker). */
    Mono<Integer> processPending(int batchSize);

    record MemoryExtractionRequest(
            String userId,
            String botId,
            String conversationId,
            String taskId,
            String goal,
            String result,
            Map<String, Object> metadata) {
        public MemoryExtractionRequest {
            metadata = metadata == null ? Map.of() : Map.copyOf(metadata);
        }
    }
}
