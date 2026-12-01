package com.example.grokbot.task.repository;

import com.example.grokbot.agent.domain.AgentTask;
import java.util.Optional;
import reactor.core.publisher.Mono;

/**
 * Extra lookup port used by the task service to honour idempotency keys.
 *
 * <p>It is intentionally declared in the task module instead of editing the shared
 * {@link com.example.grokbot.agent.repository.AgentTaskRepository} contract; the task repository
 * adapter implements both interfaces.
 */
public interface TaskIdempotencyStore {

    /** @return the task previously created for the tenant and idempotency key, if any. */
    Mono<Optional<AgentTask>> findByIdempotencyKey(String userId, String idempotencyKey);
}
