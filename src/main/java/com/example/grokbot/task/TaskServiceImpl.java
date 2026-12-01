package com.example.grokbot.task;

import com.example.grokbot.agent.domain.AgentTask;
import com.example.grokbot.agent.repository.AgentTaskRepository;
import com.example.grokbot.common.enums.PlatformEventType;
import com.example.grokbot.common.enums.TaskStatus;
import com.example.grokbot.common.error.ConflictException;
import com.example.grokbot.common.error.InvalidRequestException;
import com.example.grokbot.common.error.NotFoundException;
import com.example.grokbot.common.util.Ids;
import com.example.grokbot.common.util.Texts;
import com.example.grokbot.infrastructure.config.AutoBotProperties;
import com.example.grokbot.task.domain.SubmitTaskCommand;
import com.example.grokbot.task.domain.TaskQuery;
import com.example.grokbot.task.queue.TaskQueue;
import com.example.grokbot.task.repository.TaskIdempotencyStore;
import com.example.grokbot.task.repository.TaskQueryStore;
import com.example.grokbot.task.support.RuntimeEventPublisher;
import com.example.grokbot.task.support.TaskPayloads;
import java.time.Clock;
import java.time.Instant;
import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Lazy;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;

/**
 * Default {@link TaskService}: the write model of the task runtime.
 *
 * <p>Responsibilities: idempotent submission, tenant scoped reads, cancellation, manual retry,
 * child task resolution and lifecycle event publication. Execution itself is delegated to
 * {@link TaskDispatcher} through the queue (or directly when the queue is disabled).
 */
@Service
public class TaskServiceImpl implements TaskService {

    private static final Logger log = LoggerFactory.getLogger(TaskServiceImpl.class);

    private static final List<TaskStatus> ACTIVE_STATUSES = List.copyOf(
            EnumSet.of(TaskStatus.CREATED, TaskStatus.QUEUED, TaskStatus.RUNNING,
                    TaskStatus.WAITING_APPROVAL, TaskStatus.WAITING_CHILDREN, TaskStatus.PAUSED,
                    TaskStatus.RETRYING));

    private final AgentTaskRepository taskRepository;
    private final TaskIdempotencyStore idempotencyStore;
    private final TaskQueryStore queryStore;
    private final TaskQueue queue;
    private final RuntimeEventPublisher eventPublisher;
    private final AutoBotProperties properties;
    private final Clock clock;
    private final TaskDispatcher dispatcher;
    private ObjectProvider<ChildResultAggregator> childResultAggregator;

    /** In-flight submissions keyed by tenant+idempotency key, so concurrent duplicates replay one creation. */
    private final ConcurrentHashMap<String, Mono<AgentTask>> inFlight = new ConcurrentHashMap<>();

    public TaskServiceImpl(AgentTaskRepository taskRepository,
            TaskIdempotencyStore idempotencyStore,
            TaskQueryStore queryStore,
            TaskQueue queue,
            RuntimeEventPublisher eventPublisher,
            AutoBotProperties properties,
            Clock clock,
            @Lazy TaskDispatcher dispatcher) {
        this.taskRepository = taskRepository;
        this.idempotencyStore = idempotencyStore;
        this.queryStore = queryStore;
        this.queue = queue;
        this.eventPublisher = eventPublisher;
        this.properties = properties;
        this.clock = clock;
        this.dispatcher = dispatcher;
    }

    /** Optional agent-module hook; absent in unit tests and plain task-runtime slices. */
    @Autowired(required = false)
    public void setChildResultAggregator(
            ObjectProvider<ChildResultAggregator> childResultAggregator) {
        this.childResultAggregator = childResultAggregator;
    }

    @Override
    public Mono<AgentTask> submit(SubmitTaskCommand command) {
        validate(command);
        String key = command.idempotencyKey();
        if (Texts.isBlank(key)) {
            return doSubmit(command);
        }
        String cacheKey = command.userId() + "|" + key;
        Mono<AgentTask> created = doSubmit(command).cache();
        Mono<AgentTask> existing = inFlight.putIfAbsent(cacheKey, created);
        Mono<AgentTask> result = existing == null ? created : existing;
        return result.doFinally(signal -> inFlight.remove(cacheKey, result));
    }

    @Override
    public Mono<AgentTask> get(String taskId) {
        return taskRepository.findById(taskId)
                .switchIfEmpty(Mono.error(new NotFoundException("task", taskId)));
    }

    @Override
    public Mono<AgentTask> get(String userId, String taskId) {
        return taskRepository.findById(userId, taskId)
                .switchIfEmpty(Mono.error(new NotFoundException("task", taskId)));
    }

    @Override
    public Mono<List<AgentTask>> list(TaskQuery query) {
        return queryStore.query(query).collectList();
    }

    @Override
    public Mono<AgentTask> cancel(String taskId) {
        Instant now = Instant.now(clock);
        return taskRepository.findById(taskId)
                .switchIfEmpty(Mono.error(new NotFoundException("task", taskId)))
                .flatMap(task -> {
                    if (task.status() == null || task.status().isTerminal()) {
                        return Mono.just(task);
                    }
                    return taskRepository.cancel(taskId, now)
                            .flatMap(cancelled -> {
                                Mono<Void> propagation = Boolean.TRUE.equals(cancelled)
                                        ? eventPublisher.emit(task, null,
                                                PlatformEventType.TASK_STATUS_CHANGED,
                                                TaskPayloads.status(task,
                                                        task.status() == null ? null
                                                                : task.status().name(),
                                                        "CANCELLED", "cancel requested"))
                                                .then(eventPublisher.emit(task, null,
                                                        PlatformEventType.TASK_CANCELLED,
                                                        TaskPayloads.lifecycle(task)))
                                                .then(Mono.defer(() -> dispatcher.cancel(taskId)))
                                                .then(Mono.defer(() -> notifyParent(task)))
                                        : Mono.empty();
                                return propagation.then(taskRepository.findById(taskId))
                                        .defaultIfEmpty(task);
                            });
                });
    }

    @Override
    public Mono<AgentTask> pause(String taskId) {
        Instant now = Instant.now(clock);
        return taskRepository.findById(taskId)
                .switchIfEmpty(Mono.error(new NotFoundException("task", taskId)))
                .flatMap(task -> {
                    if (task.status() == null || task.status().isTerminal()
                            || task.status() == TaskStatus.PAUSED) {
                        return Mono.just(task);
                    }
                    return dispatcher.pause(taskId)
                            .then(taskRepository.pause(taskId, now))
                            .flatMap(paused -> {
                                if (!Boolean.TRUE.equals(paused)) {
                                    return taskRepository.findById(taskId).defaultIfEmpty(task);
                                }
                                return eventPublisher.emit(task, null,
                                                PlatformEventType.TASK_STATUS_CHANGED,
                                                TaskPayloads.status(task,
                                                        task.status() == null ? null
                                                                : task.status().name(),
                                                        "PAUSED", "pause requested"))
                                        .then(eventPublisher.emit(task, null,
                                                PlatformEventType.TASK_PAUSED,
                                                TaskPayloads.lifecycle(task)))
                                        .then(taskRepository.findById(taskId))
                                        .defaultIfEmpty(task);
                            });
                });
    }

    @Override
    public Mono<AgentTask> resume(String taskId) {
        Instant now = Instant.now(clock);
        return taskRepository.findById(taskId)
                .switchIfEmpty(Mono.error(new NotFoundException("task", taskId)))
                .flatMap(task -> {
                    if (task.status() != TaskStatus.PAUSED) {
                        return Mono.just(task);
                    }
                    return taskRepository.resume(taskId, now)
                            .flatMap(resumed -> {
                                if (!Boolean.TRUE.equals(resumed)) {
                                    return taskRepository.findById(taskId).defaultIfEmpty(task);
                                }
                                return eventPublisher.emit(task, null,
                                                PlatformEventType.TASK_STATUS_CHANGED,
                                                TaskPayloads.status(task, "PAUSED", "QUEUED",
                                                        "resume requested"))
                                        .then(eventPublisher.emit(task, null,
                                                PlatformEventType.TASK_RESUMED,
                                                TaskPayloads.lifecycle(task)))
                                        .then(route(taskId))
                                        .then(taskRepository.findById(taskId))
                                        .defaultIfEmpty(task);
                            });
                });
    }

    @Override
    public Mono<AgentTask> retry(String taskId) {
        Instant now = Instant.now(clock);
        return taskRepository.findById(taskId)
                .switchIfEmpty(Mono.error(new NotFoundException("task", taskId)))
                .flatMap(task -> {
                    TaskStatus status = task.status();
                    if (status == TaskStatus.SUCCEEDED || status == TaskStatus.CANCELLED
                            || status == TaskStatus.EXPIRED) {
                        return Mono.error(new ConflictException(
                                "Task " + taskId + " cannot be retried from " + status));
                    }
                    if (status == TaskStatus.RUNNING) {
                        return Mono.error(new ConflictException(
                                "Task " + taskId + " is running; cancel it before retrying"));
                    }
                    return taskRepository.prepareRetry(taskId, "manual retry requested", now)
                            .flatMap(prepared -> {
                                if (!Boolean.TRUE.equals(prepared)) {
                                    return taskRepository.findById(taskId).defaultIfEmpty(task);
                                }
                                int nextAttempt = Math.max(1, task.attempts() + 1);
                                return eventPublisher.emit(task, null,
                                                PlatformEventType.TASK_STATUS_CHANGED,
                                                TaskPayloads.status(task,
                                                        task.status() == null ? null
                                                                : task.status().name(),
                                                        "RETRYING", "manual retry requested"))
                                        .then(eventPublisher.emit(task, null,
                                                PlatformEventType.TASK_RETRYING,
                                                TaskPayloads.retrying("manual retry requested",
                                                        nextAttempt)))
                                        .then(route(taskId))
                                        .then(taskRepository.findById(taskId))
                                        .defaultIfEmpty(task);
                            });
                });
    }

    @Override
    public Mono<List<AgentTask>> children(String taskId) {
        return taskRepository.findByParent(taskId).collectList();
    }

    @Override
    public Mono<List<AgentTask>> listByConversation(String userId, String conversationId) {
        if (Texts.isBlank(userId) || Texts.isBlank(conversationId)) {
            return Mono.just(List.of());
        }
        return taskRepository.findByConversation(userId, conversationId).collectList();
    }

    @Override
    public Mono<Integer> activeChildren(String parentTaskId) {
        return taskRepository.countByParentAndStatusIn(parentTaskId, ACTIVE_STATUSES)
                .map(Long::intValue);
    }

    /**
     * Resolves a parent task parked in {@link TaskStatus#WAITING_CHILDREN}.
     *
     * <p>When every child reached a terminal state the parent succeeds with the aggregated child
     * summaries. If at least one child failed the parent is put back in {@code RETRYING} (or
     * {@code FAILED} when its attempts are exhausted) so it can replan or report the failure.
     */
    @Override
    public Mono<Void> onChildCompleted(String parentTaskId) {
        if (Texts.isBlank(parentTaskId)) {
            return Mono.empty();
        }
        return taskRepository.findByParent(parentTaskId)
                .collectList()
                .flatMap(children -> {
                    if (children.isEmpty()) {
                        return Mono.empty();
                    }
                    boolean anyActive = children.stream()
                            .anyMatch(child -> child.status() == null || !child.status().isTerminal());
                    if (anyActive) {
                        return Mono.empty();
                    }
                    return taskRepository.findById(parentTaskId)
                            .flatMap(parent -> resolveParent(parent, children));
                });
    }

    @Override
    public Mono<Long> count(String userId, TaskStatus status) {
        return taskRepository.findByUser(userId, status, Integer.MAX_VALUE, 0).count();
    }

    /**
     * Uses the optional agent-side aggregator (Brain structured/LLM synthesis) and falls back to the
     * deterministic child summary concatenation when it is absent or fails.
     */
    private Mono<String> aggregateChildResults(AgentTask parent, List<AgentTask> children) {
        ChildResultAggregator aggregator = childResultAggregator == null ? null
                : childResultAggregator.getIfAvailable();
        Mono<String> fallback = Mono.fromSupplier(() -> summarize(children));
        if (aggregator == null) {
            return fallback;
        }
        return aggregator.aggregate(parent.taskId(), children)
                .map(text -> Texts.isBlank(text) ? summarize(children)
                        : Texts.headTail(text, 3000, 1000))
                .onErrorResume(error -> {
                    log.warn("Child result aggregation failed for parent {}, using fallback: {}",
                            parent.taskId(), error.toString());
                    return fallback;
                })
                .defaultIfEmpty(summarize(children));
    }

    private Mono<Void> resolveParent(AgentTask parent, List<AgentTask> children) {
        if (parent.status() != TaskStatus.WAITING_CHILDREN) {
            return Mono.empty();
        }
        Instant now = Instant.now(clock);
        List<AgentTask> failed = children.stream()
                .filter(child -> child.status() != TaskStatus.SUCCEEDED)
                .toList();
        if (failed.isEmpty()) {
            return aggregateChildResults(parent, children).flatMap(summary ->
                    taskRepository.markSucceeded(parent.taskId(), summary, now)
                            .then(eventPublisher.emit(parent, null, PlatformEventType.TASK_COMPLETED,
                                    TaskPayloads.completed(parent, summary, summary)))
                            .then(eventPublisher.emit(parent, null,
                                    PlatformEventType.MEMORY_EXTRACT_REQUESTED,
                                    TaskPayloads.memoryExtraction(parent, summary, summary)))
                            .then(Mono.defer(() -> notifyParent(parent)))
                            .then());
        }
        String error = "child task(s) failed: " + failed.stream()
                .map(AgentTask::taskId).toList();
        if (parent.attempts() >= Math.max(1, parent.maxAttempts())) {
            return taskRepository.markFailed(parent.taskId(), error, now)
                    .then(eventPublisher.emit(parent, null, PlatformEventType.TASK_FAILED,
                            TaskPayloads.failed(parent, error)))
                    .then(Mono.defer(() -> notifyParent(parent)))
                    .then();
        }
        return taskRepository.markStatus(parent.taskId(), TaskStatus.WAITING_CHILDREN,
                        TaskStatus.RETRYING, now)
                .then(eventPublisher.emit(parent, null, PlatformEventType.TASK_RETRYING,
                        TaskPayloads.retrying(error, Math.max(1, parent.attempts() + 1))))
                .then(route(parent.taskId()))
                .then();
    }

    private Mono<AgentTask> doSubmit(SubmitTaskCommand command) {
        String framework = Texts.isBlank(command.framework())
                ? properties.getAgent().getFramework()
                : command.framework();
        int maxAttempts = Math.max(1, properties.getTask().getMaxAttempts());
        boolean queueEnabled = properties.getTask().isQueueEnabled();
        TaskStatus initialStatus = queueEnabled ? TaskStatus.QUEUED : TaskStatus.CREATED;
        String key = command.idempotencyKey();
        return idempotencyStore.findByIdempotencyKey(command.userId(), key)
                .flatMap(existing -> existing
                        .<Mono<AgentTask>>map(Mono::just)
                        .orElseGet(() -> createAndRoute(command, framework, maxAttempts,
                                initialStatus, queueEnabled)));
    }

    private Mono<AgentTask> createAndRoute(SubmitTaskCommand command, String framework,
            int maxAttempts, TaskStatus initialStatus, boolean queueEnabled) {
        Instant now = Instant.now(clock);
        AgentTask task = new AgentTask(
                Ids.newId("task"),
                blankToNull(command.parentTaskId()),
                command.userId(),
                command.botId(),
                null,
                command.conversationId(),
                command.goal(),
                initialStatus,
                command.priority(),
                command.context(),
                null,
                null,
                0,
                maxAttempts,
                null,
                null,
                blankToNull(command.idempotencyKey()),
                framework,
                now,
                now,
                null,
                null);
        Mono<Void> queuedEvent = queueEnabled
                ? eventPublisher.emit(task, null, PlatformEventType.TASK_QUEUED,
                        TaskPayloads.lifecycle(task))
                : Mono.empty();
        return taskRepository.create(task)
                .flatMap(created -> eventPublisher.emit(created, null, PlatformEventType.TASK_CREATED,
                                TaskPayloads.lifecycle(created))
                        .then(queuedEvent)
                        .then(route(created.taskId()))
                        .thenReturn(created))
                .flatMap(created -> taskRepository.findById(created.taskId()).defaultIfEmpty(created));
    }

    /**
     * Routes a queued task: through the durable queue when enabled, otherwise straight to the
     * dispatcher. The immediate path is fire-and-forget so submission never waits for a run.
     */
    private Mono<Void> route(String taskId) {
        if (!properties.getTask().isQueueEnabled()) {
            return Mono.fromRunnable(() -> dispatcher.dispatch(taskId)
                    .subscribeOn(Schedulers.boundedElastic())
                    .subscribe(null, error -> log.warn(
                            "Immediate dispatch failed for task {}: {}", taskId, error.toString())));
        }
        return queue.enqueue(taskId);
    }

    private Mono<Void> notifyParent(AgentTask task) {
        if (Texts.isBlank(task.parentTaskId())) {
            return Mono.empty();
        }
        return Mono.defer(() -> taskService().onChildCompleted(task.parentTaskId()))
                .onErrorResume(error -> {
                    log.warn("Failed to resolve parent task {} after child {}: {}",
                            task.parentTaskId(), task.taskId(), error.toString());
                    return Mono.empty();
                });
    }

    private TaskService taskService() {
        return this;
    }

    private static String summarize(List<AgentTask> children) {
        StringBuilder summary = new StringBuilder();
        for (AgentTask child : children) {
            if (!Texts.isBlank(child.resultSummary())) {
                if (!summary.isEmpty()) {
                    summary.append(' ');
                }
                summary.append(child.resultSummary());
            }
        }
        String text = summary.toString().strip();
        if (text.isEmpty()) {
            return children.size() + " child task(s) completed";
        }
        return Texts.truncate(text, 2000);
    }

    private static void validate(SubmitTaskCommand command) {
        if (command == null) {
            throw new InvalidRequestException("command is required");
        }
        if (Texts.isBlank(command.userId())) {
            throw new InvalidRequestException("userId is required");
        }
        if (Texts.isBlank(command.goal())) {
            throw new InvalidRequestException("goal is required");
        }
    }

    private static String blankToNull(String value) {
        return Texts.isBlank(value) ? null : value.trim();
    }

    private static String normalize(String framework) {
        return framework == null ? null : framework.trim().toLowerCase(Locale.ROOT);
    }

    /** Kept for diagnostics/tests. */
    Map<String, Mono<AgentTask>> inFlightSubmissions() {
        return Map.copyOf(inFlight);
    }
}