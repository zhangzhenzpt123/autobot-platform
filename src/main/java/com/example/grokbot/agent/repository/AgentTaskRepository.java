package com.example.grokbot.agent.repository;

import com.example.grokbot.agent.domain.AgentTask;
import com.example.grokbot.common.enums.TaskStatus;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

/**
 * Persistence port of the task runtime. Status changes use conditional updates (CAS) so only one
 * worker can win a task; never read-then-write.
 */
public interface AgentTaskRepository {

    Mono<AgentTask> create(AgentTask task);

    Mono<AgentTask> findById(String taskId);

    Mono<AgentTask> findById(String userId, String taskId);

    Flux<AgentTask> findByUser(String userId, TaskStatus status, int limit, int offset);

    Flux<AgentTask> findByBot(String userId, String botId, int limit, int offset);

    Flux<AgentTask> findByConversation(String userId, String conversationId);

    Flux<AgentTask> findByParent(String parentTaskId);

    Mono<Long> countByParentAndStatusIn(String parentTaskId, List<TaskStatus> statuses);

    /** Atomically claim a task for execution. Returns true only for the winning worker. */
    Mono<Boolean> markRunning(String taskId, String workerId, Instant leaseExpiresAt, Instant now);

    Mono<Boolean> renewLease(String taskId, String workerId, Instant leaseExpiresAt, Instant now);

    Mono<Boolean> markStatus(String taskId, TaskStatus expected, TaskStatus target, Instant now);

    Mono<Boolean> markSucceeded(String taskId, String resultSummary, Instant now);

    Mono<Boolean> markFailed(String taskId, String error, Instant now);

    Mono<Boolean> prepareRetry(String taskId, String error, Instant now);

    Mono<Boolean> markWaitingChildren(String taskId, Instant now);

    Mono<Boolean> cancel(String taskId, Instant now);

    Mono<Boolean> pause(String taskId, Instant now);

    Mono<Boolean> resume(String taskId, Instant now);

    Flux<AgentTask> findStaleRunning(Instant leaseBefore, int limit);

    Flux<AgentTask> findQueued(int limit);

    Mono<Boolean> updateContext(String taskId, Map<String, Object> context, Instant now);
}