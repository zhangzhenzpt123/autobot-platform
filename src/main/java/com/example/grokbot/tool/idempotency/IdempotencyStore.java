package com.example.grokbot.tool.idempotency;

import com.example.grokbot.tool.domain.ToolExecutionResult;
import java.time.Instant;
import java.util.Optional;
import reactor.core.publisher.Mono;

/**
 * Idempotency key store for tool invocations (insert-if-absent claim, completed result replay,
 * release on failure). The default adapter uses the shared document store.
 */
public interface IdempotencyStore {

    String STATUS_IN_PROGRESS = "IN_PROGRESS";
    String STATUS_COMPLETED = "COMPLETED";

    Mono<Optional<IdempotentRecord>> find(String userId, String idempotencyKey);

    Mono<Boolean> claim(IdempotentRecord record);

    Mono<Void> complete(String userId, String idempotencyKey, ToolExecutionResult result);

    Mono<Void> release(String userId, String idempotencyKey);

    record IdempotentRecord(
            String userId,
            String idempotencyKey,
            String toolId,
            String status,
            ToolExecutionResult result,
            Instant createdAt,
            Instant expiresAt) {
    }
}
