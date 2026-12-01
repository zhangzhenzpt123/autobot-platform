package com.example.grokbot.task.repository;

import com.example.grokbot.agent.domain.AgentTask;
import com.example.grokbot.agent.repository.AgentTaskRepository;
import com.example.grokbot.common.enums.TaskStatus;
import com.example.grokbot.common.persistence.Collections;
import com.example.grokbot.infrastructure.persistence.DocumentStore;
import com.example.grokbot.task.domain.TaskQuery;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

/**
 * {@link AgentTaskRepository} adapter backed by {@link DocumentStore}.
 *
 * <p>Every state change is a conditional update ({@code $set} guarded by the expected status), so a
 * task is claimed by exactly one worker even when many pods race on the same queued task. Reads are
 * always tenant scoped when the port carries a {@code userId}.
 *
 * <p>Collections: {@link Collections#AGENT_TASKS}.
 */
@Component
public class AgentTaskRepositoryImpl implements AgentTaskRepository, TaskIdempotencyStore, TaskQueryStore {

    private static final String COLLECTION = Collections.AGENT_TASKS;

    /** Statuses a worker may claim. */
    private static final List<String> CLAIMABLE = List.of(
            TaskStatus.CREATED.name(), TaskStatus.QUEUED.name(), TaskStatus.RETRYING.name());

    /** Statuses that can still be failed or cancelled. */
    private static final List<String> ACTIVE = List.of(
            TaskStatus.CREATED.name(), TaskStatus.QUEUED.name(), TaskStatus.RUNNING.name(),
            TaskStatus.WAITING_APPROVAL.name(), TaskStatus.WAITING_CHILDREN.name(),
            TaskStatus.PAUSED.name(), TaskStatus.RETRYING.name());

    private final DocumentStore store;

    public AgentTaskRepositoryImpl(DocumentStore store) {
        this.store = store;
    }

    @Override
    public Mono<AgentTask> create(AgentTask task) {
        return store.save(COLLECTION, task.taskId(), TaskDocuments.task(task)).thenReturn(task);
    }

    @Override
    public Mono<AgentTask> findById(String taskId) {
        return store.<Map>findById(COLLECTION, taskId, Map.class)
                .flatMap(found -> found.<Mono<AgentTask>>map(doc -> Mono.just(TaskDocuments.task(doc)))
                        .orElseGet(Mono::empty));
    }

    @Override
    public Mono<AgentTask> findById(String userId, String taskId) {
        if (userId == null || taskId == null) {
            return Mono.empty();
        }
        Map<String, Object> filter = filter("_id", taskId, "userId", userId);
        return findFirst(filter);
    }

    @Override
    public Flux<AgentTask> findByUser(String userId, TaskStatus status, int limit, int offset) {
        Map<String, Object> filter = filter("userId", userId);
        if (status != null) {
            filter.put("status", status.name());
        }
        return find(filter, sort("createdAt", -1), limit, offset);
    }

    @Override
    public Flux<AgentTask> findByBot(String userId, String botId, int limit, int offset) {
        return find(filter("userId", userId, "botId", botId), sort("createdAt", -1), limit, offset);
    }

    @Override
    public Flux<AgentTask> findByConversation(String userId, String conversationId) {
        if (userId == null || conversationId == null) {
            return Flux.empty();
        }
        return find(filter("userId", userId, "conversationId", conversationId),
                sort("createdAt", 1), 0, 0);
    }

    @Override
    public Flux<AgentTask> findByParent(String parentTaskId) {
        return find(filter("parentTaskId", parentTaskId), sort("createdAt", 1), 0, 0);
    }

    @Override
    public Mono<Long> countByParentAndStatusIn(String parentTaskId, List<TaskStatus> statuses) {
        List<String> names = statuses == null ? List.of()
                : statuses.stream().map(TaskStatus::name).toList();
        if (names.isEmpty()) {
            return Mono.just(0L);
        }
        return store.count(COLLECTION, filter("parentTaskId", parentTaskId,
                "status", Map.of("$in", names)));
    }

    @Override
    public Mono<Boolean> markRunning(String taskId, String workerId, Instant leaseExpiresAt, Instant now) {
        Map<String, Object> update = update(
                set("status", TaskStatus.RUNNING.name(),
                        "leaseOwner", workerId,
                        "leaseExpiresAt", TaskDocuments.millis(leaseExpiresAt),
                        "updatedAt", TaskDocuments.millis(now),
                        "finishedAt", null),
                Map.of("$inc", Map.of("attempts", 1L)),
                Map.of("$max", Map.of("startedAt", TaskDocuments.millis(now))));
        Map<String, Object> filter = filter("_id", taskId);
        filter.put("status", Map.of("$in", CLAIMABLE));
        return store.updateFirst(COLLECTION, filter, update);
    }

    @Override
    public Mono<Boolean> renewLease(String taskId, String workerId, Instant leaseExpiresAt, Instant now) {
        Map<String, Object> filter = filter("_id", taskId,
                "status", TaskStatus.RUNNING.name(),
                "leaseOwner", workerId);
        Map<String, Object> update = Map.of("$set", set(
                "leaseExpiresAt", TaskDocuments.millis(leaseExpiresAt),
                "updatedAt", TaskDocuments.millis(now)));
        return store.updateFirst(COLLECTION, filter, update);
    }

    @Override
    public Mono<Boolean> markStatus(String taskId, TaskStatus expected, TaskStatus target, Instant now) {
        if (expected == null || target == null || !expected.canTransitionTo(target)) {
            return Mono.just(false);
        }
        Map<String, Object> filter = filter("_id", taskId, "status", expected.name());
        Map<String, Object> update = Map.of("$set", set(
                "status", target.name(),
                "updatedAt", TaskDocuments.millis(now)));
        return store.updateFirst(COLLECTION, filter, update);
    }

    @Override
    public Mono<Boolean> markSucceeded(String taskId, String resultSummary, Instant now) {
        Map<String, Object> filter = filter("_id", taskId);
        filter.put("status", Map.of("$in", List.of(
                TaskStatus.RUNNING.name(), TaskStatus.WAITING_CHILDREN.name())));
        Map<String, Object> update = Map.of("$set", set(
                "status", TaskStatus.SUCCEEDED.name(),
                "resultSummary", resultSummary,
                "error", null,
                "leaseOwner", null,
                "leaseExpiresAt", null,
                "updatedAt", TaskDocuments.millis(now),
                "finishedAt", TaskDocuments.millis(now)));
        return store.updateFirst(COLLECTION, filter, update);
    }

    @Override
    public Mono<Boolean> markFailed(String taskId, String error, Instant now) {
        Map<String, Object> filter = filter("_id", taskId);
        filter.put("status", Map.of("$in", ACTIVE));
        Map<String, Object> update = Map.of("$set", set(
                "status", TaskStatus.FAILED.name(),
                "error", error,
                "leaseOwner", null,
                "leaseExpiresAt", null,
                "updatedAt", TaskDocuments.millis(now),
                "finishedAt", TaskDocuments.millis(now)));
        return store.updateFirst(COLLECTION, filter, update);
    }

    @Override
    public Mono<Boolean> prepareRetry(String taskId, String error, Instant now) {
        Map<String, Object> filter = filter("_id", taskId);
        filter.put("status", Map.of("$in", List.of(
                TaskStatus.RUNNING.name(), TaskStatus.WAITING_APPROVAL.name(),
                TaskStatus.WAITING_CHILDREN.name(), TaskStatus.RETRYING.name(),
                TaskStatus.FAILED.name())));
        Map<String, Object> update = Map.of("$set", set(
                "status", TaskStatus.RETRYING.name(),
                "error", error,
                "leaseOwner", null,
                "leaseExpiresAt", null,
                "finishedAt", null,
                "updatedAt", TaskDocuments.millis(now)));
        return store.updateFirst(COLLECTION, filter, update);
    }

    @Override
    public Mono<Boolean> markWaitingChildren(String taskId, Instant now) {
        Map<String, Object> filter = filter("_id", taskId, "status", TaskStatus.RUNNING.name());
        Map<String, Object> update = Map.of("$set", set(
                "status", TaskStatus.WAITING_CHILDREN.name(),
                "leaseOwner", null,
                "leaseExpiresAt", null,
                "updatedAt", TaskDocuments.millis(now)));
        return store.updateFirst(COLLECTION, filter, update);
    }

    @Override
    public Mono<Boolean> cancel(String taskId, Instant now) {
        Map<String, Object> filter = filter("_id", taskId);
        filter.put("status", Map.of("$in", ACTIVE));
        Map<String, Object> update = Map.of("$set", set(
                "status", TaskStatus.CANCELLED.name(),
                "leaseOwner", null,
                "leaseExpiresAt", null,
                "updatedAt", TaskDocuments.millis(now),
                "finishedAt", TaskDocuments.millis(now)));
        return store.updateFirst(COLLECTION, filter, update);
    }

    @Override
    public Mono<Boolean> pause(String taskId, Instant now) {
        Map<String, Object> filter = filter("_id", taskId);
        filter.put("status", Map.of("$in", List.of(
                TaskStatus.CREATED.name(), TaskStatus.QUEUED.name(), TaskStatus.RUNNING.name(),
                TaskStatus.WAITING_APPROVAL.name(), TaskStatus.WAITING_CHILDREN.name(),
                TaskStatus.RETRYING.name())));
        Map<String, Object> update = Map.of("$set", set(
                "status", TaskStatus.PAUSED.name(),
                "leaseOwner", null,
                "leaseExpiresAt", null,
                "updatedAt", TaskDocuments.millis(now),
                "finishedAt", null));
        return store.updateFirst(COLLECTION, filter, update);
    }

    @Override
    public Mono<Boolean> resume(String taskId, Instant now) {
        Map<String, Object> filter = filter("_id", taskId, "status", TaskStatus.PAUSED.name());
        Map<String, Object> update = Map.of("$set", set(
                "status", TaskStatus.QUEUED.name(),
                "error", null,
                "leaseOwner", null,
                "leaseExpiresAt", null,
                "updatedAt", TaskDocuments.millis(now),
                "finishedAt", null));
        return store.updateFirst(COLLECTION, filter, update);
    }

    @Override
    public Flux<AgentTask> findStaleRunning(Instant leaseBefore, int limit) {
        Map<String, Object> filter = filter("status", TaskStatus.RUNNING.name());
        List<Map<String, Object>> leaseClauses = new ArrayList<>();
        leaseClauses.add(Map.of("leaseExpiresAt", Map.of("$lt", TaskDocuments.millis(leaseBefore))));
        Map<String, Object> missingLease = new LinkedHashMap<>();
        missingLease.put("leaseExpiresAt", null);
        leaseClauses.add(missingLease);
        filter.put("$or", leaseClauses);
        return find(filter, sort("leaseExpiresAt", 1), limit, 0);
    }

    @Override
    public Flux<AgentTask> findQueued(int limit) {
        return find(filter("status", TaskStatus.QUEUED.name()),
                sort("priorityWeight", -1, "createdAt", 1), limit, 0);
    }

    @Override
    public Mono<Boolean> updateContext(String taskId, Map<String, Object> context, Instant now) {
        Map<String, Object> update = Map.of("$set", set(
                "context", context == null ? Map.of() : context,
                "updatedAt", TaskDocuments.millis(now)));
        return store.updateFirst(COLLECTION, filter("_id", taskId), update);
    }

    @Override
    public Mono<Optional<AgentTask>> findByIdempotencyKey(String userId, String idempotencyKey) {
        if (userId == null || idempotencyKey == null || idempotencyKey.isBlank()) {
            return Mono.just(Optional.empty());
        }
        return findFirst(filter("userId", userId, "idempotencyKey", idempotencyKey))
                .map(Optional::of)
                .defaultIfEmpty(Optional.empty());
    }

    @Override
    public Flux<AgentTask> query(TaskQuery query) {
        Map<String, Object> filter = new LinkedHashMap<>();
        if (query.userId() != null) {
            filter.put("userId", query.userId());
        }
        if (query.botId() != null) {
            filter.put("botId", query.botId());
        }
        if (query.parentTaskId() != null) {
            filter.put("parentTaskId", query.parentTaskId());
        }
        if (query.status() != null) {
            filter.put("status", query.status().name());
        }
        return find(filter, sort("createdAt", -1), query.limit(), query.offset());
    }

    private Mono<AgentTask> findFirst(Map<String, Object> filter) {
        return store.<Map>find(COLLECTION, filter, null, 1, 0, Map.class)
                .next()
                .map(TaskDocuments::task);
    }

    private Flux<AgentTask> find(Map<String, Object> filter, Map<String, Object> sort,
            int limit, int offset) {
        return store.<Map>find(COLLECTION, filter, sort, limit, offset, Map.class)
                .map(TaskDocuments::task);
    }

    private static Map<String, Object> filter(Object... keyValues) {
        Map<String, Object> filter = new LinkedHashMap<>();
        for (int i = 0; i + 1 < keyValues.length; i += 2) {
            filter.put(String.valueOf(keyValues[i]), keyValues[i + 1]);
        }
        return filter;
    }

    private static Map<String, Object> sort(Object... fieldAndDirection) {
        Map<String, Object> sort = new LinkedHashMap<>();
        for (int i = 0; i + 1 < fieldAndDirection.length; i += 2) {
            sort.put(String.valueOf(fieldAndDirection[i]), fieldAndDirection[i + 1]);
        }
        return sort;
    }

    private static Map<String, Object> set(Object... keyValues) {
        Map<String, Object> set = new LinkedHashMap<>();
        for (int i = 0; i + 1 < keyValues.length; i += 2) {
            set.put(String.valueOf(keyValues[i]), keyValues[i + 1]);
        }
        return set;
    }

    private static Map<String, Object> update(Map<String, Object> set,
            Map<String, Object>... extra) {
        Map<String, Object> update = new LinkedHashMap<>();
        update.put("$set", set);
        for (Map<String, Object> part : extra) {
            update.putAll(part);
        }
        return update;
    }
}