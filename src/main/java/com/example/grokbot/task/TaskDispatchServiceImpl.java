package com.example.grokbot.task;

import com.example.grokbot.agent.domain.AgentExecutionContext;
import com.example.grokbot.agent.domain.AgentRun;
import com.example.grokbot.agent.domain.AgentRuntimeEvent;
import com.example.grokbot.agent.domain.AgentTask;
import com.example.grokbot.agent.domain.RunCheckpoint;
import com.example.grokbot.agent.repository.AgentRunRepository;
import com.example.grokbot.agent.repository.AgentTaskRepository;
import com.example.grokbot.agent.repository.RunCheckpointRepository;
import com.example.grokbot.agent.runtime.AgentRuntime;
import com.example.grokbot.agent.runtime.AgentRuntimeRegistry;
import com.example.grokbot.common.enums.PlatformEventType;
import com.example.grokbot.common.enums.RunStatus;
import com.example.grokbot.common.enums.TaskStatus;
import com.example.grokbot.common.error.ConflictException;
import com.example.grokbot.common.error.NotFoundException;
import com.example.grokbot.common.error.RuntimeExecutionException;
import com.example.grokbot.common.util.Ids;
import com.example.grokbot.common.util.JsonUtils;
import com.example.grokbot.common.util.Texts;
import com.example.grokbot.event.EventPayloadKeys;
import com.example.grokbot.infrastructure.config.AutoBotProperties;
import com.example.grokbot.task.queue.TaskQueue;
import com.example.grokbot.task.support.BoundedConcurrencyGate;
import com.example.grokbot.task.support.RuntimeEventPublisher;
import com.example.grokbot.task.support.TaskPayloads;
import com.example.grokbot.usage.TokenUsage;
import com.example.grokbot.usage.TokenUsageRecorder;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Lazy;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

/**
 * Default {@link TaskDispatcher}.
 *
 * <p>Execution pipeline of one attempt:
 * <ol>
 *   <li>atomic claim through {@link AgentTaskRepository#markRunning} (CAS on
 *       CREATED/QUEUED/RETRYING) so exactly one worker wins;</li>
 *   <li>create an {@link AgentRun}, resolve the runtime adapter and build the
 *       {@link com.example.grokbot.agent.domain.AgentExecutionContext} (with checkpoint resume
 *       metadata) through {@link TaskExecutionContextFactory};</li>
 *   <li>stream runtime events, publish them, persist a checkpoint after every completed tool
 *       step;</li>
 *   <li>terminal handling: success completes task/run and triggers memory extraction, failure
 *       retries with exponential backoff up to {@code maxAttempts} or marks the task failed.</li>
 * </ol>
 *
 * <p>Parallelism is bounded by a {@link BoundedConcurrencyGate} sized with
 * {@code grokbot.agent.max-concurrent-runs}. Every run has a lease renewed by
 * {@link TaskLeaseHeartbeat}; a lost lease or a stale run is recovered by
 * {@link TaskRecoveryService}.
 */
@Service
public class TaskDispatchServiceImpl implements TaskDispatcher {

    private static final Logger log = LoggerFactory.getLogger(TaskDispatchServiceImpl.class);

    private static final Duration DEFAULT_RUN_TIMEOUT = Duration.ofMinutes(10);
    private static final Duration DEFAULT_LEASE = Duration.ofMinutes(2);
    private static final Duration MAX_RETRY_DELAY = Duration.ofMinutes(10);

    private final AgentTaskRepository taskRepository;
    private final AgentRunRepository runRepository;
    private final RunCheckpointRepository checkpointRepository;
    private final AgentRuntimeRegistry runtimeRegistry;
    private final TaskExecutionContextFactory contextFactory;
    private final RuntimeEventPublisher eventPublisher;
    private final ActiveRunRegistry activeRuns;
    private final TaskQueue queue;
    private final WorkerIdentity workerIdentity;
    private final AutoBotProperties properties;
    private final Clock clock;
    private final BoundedConcurrencyGate gate;
    private final TaskService taskService;
    private TokenUsageRecorder usageRecorder;

    public TaskDispatchServiceImpl(AgentTaskRepository taskRepository,
            AgentRunRepository runRepository,
            RunCheckpointRepository checkpointRepository,
            AgentRuntimeRegistry runtimeRegistry,
            TaskExecutionContextFactory contextFactory,
            RuntimeEventPublisher eventPublisher,
            ActiveRunRegistry activeRuns,
            TaskQueue queue,
            WorkerIdentity workerIdentity,
            AutoBotProperties properties,
            Clock clock,
            @Lazy TaskService taskService) {
        this.taskRepository = taskRepository;
        this.runRepository = runRepository;
        this.checkpointRepository = checkpointRepository;
        this.runtimeRegistry = runtimeRegistry;
        this.contextFactory = contextFactory;
        this.eventPublisher = eventPublisher;
        this.activeRuns = activeRuns;
        this.queue = queue;
        this.workerIdentity = workerIdentity;
        this.properties = properties;
        this.clock = clock;
        this.taskService = taskService;
        this.gate = new BoundedConcurrencyGate(properties.getAgent().getMaxConcurrentRuns());
    }

    /** Optional so isolated dispatcher tests do not need the usage module. */
    @Autowired(required = false)
    public void setUsageRecorder(TokenUsageRecorder usageRecorder) {
        this.usageRecorder = usageRecorder;
    }

    @Override
    public Mono<Void> dispatch(String taskId) {
        return taskRepository.findById(taskId)
                .switchIfEmpty(Mono.error(new NotFoundException("task", taskId)))
                .flatMap(task -> {
                    if (task.status() == null || task.status().isTerminal()) {
                        return Mono.empty();
                    }
                    return claimAndExecute(task);
                });
    }

    @Override
    public Mono<Void> retry(String taskId) {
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
                    return taskRepository.prepareRetry(taskId, "retry requested", now)
                            .flatMap(prepared -> {
                                if (!Boolean.TRUE.equals(prepared)) {
                                    return Mono.empty();
                                }
                                return eventPublisher.emit(task, null, PlatformEventType.TASK_RETRYING,
                                                TaskPayloads.retrying("retry requested",
                                                        Math.max(1, task.attempts() + 1)))
                                        .then(requeue(taskId));
                            });
                })
                .then();
    }

    @Override
    public Mono<Void> cancel(String taskId) {
        Instant now = Instant.now(clock);
        List<ActiveRunRegistry.ActiveRun> active = activeRuns.findByTask(taskId);
        Mono<Void> cancelActive = Flux.fromIterable(active)
                .concatMap(run -> cancelActiveRun(run, now))
                .then();
        return cancelActive
                .then(taskRepository.findById(taskId))
                .flatMap(task -> taskRepository.cancel(taskId, now)
                        .flatMap(cancelled -> {
                            if (!Boolean.TRUE.equals(cancelled)) {
                                return Mono.empty();
                            }
                            return eventPublisher.emit(task, null, PlatformEventType.TASK_CANCELLED,
                                            TaskPayloads.lifecycle(task))
                                    .then(Mono.defer(() -> notifyParent(task)));
                        }))
                .then();
    }

    @Override
    public Mono<Void> pause(String taskId) {
        Instant now = Instant.now(clock);
        List<ActiveRunRegistry.ActiveRun> active = activeRuns.findByTask(taskId);
        // Only stop the in-flight runtime here; TaskService performs the PAUSED CAS + event.
        return Flux.fromIterable(active)
                .concatMap(run -> cancelActiveRun(run, now))
                .then();
    }

    private Mono<Void> claimAndExecute(AgentTask task) {
        Instant now = Instant.now(clock);
        Duration leaseDuration = leaseDuration();
        Instant leaseExpiresAt = now.plus(leaseDuration);
        return taskRepository.markRunning(task.taskId(), workerIdentity.workerId(), leaseExpiresAt, now)
                .flatMap(claimed -> {
                    if (!Boolean.TRUE.equals(claimed)) {
                        log.debug("Task {} already claimed by another worker", task.taskId());
                        return Mono.empty();
                    }
                    return taskRepository.findById(task.taskId())
                            .flatMap(running -> eventPublisher.emit(running, null,
                                            PlatformEventType.TASK_DISPATCHED,
                                            TaskPayloads.dispatched(running,
                                                    workerIdentity.workerId(), leaseExpiresAt,
                                                    running.framework()))
                                    .then(eventPublisher.emit(running, null,
                                            PlatformEventType.TASK_STATUS_CHANGED,
                                            TaskPayloads.status(running, "QUEUED", "RUNNING",
                                                    "worker claimed the task")))
                                    .then(eventPublisher.emit(running, null,
                                            PlatformEventType.TASK_STARTED,
                                            TaskPayloads.lifecycle(running)))
                                    .then(startAttempt(running)));
                });
    }

    private Mono<Void> startAttempt(AgentTask task) {
        AgentRuntime runtime;
        try {
            runtime = resolveRuntime(task.framework());
        } catch (RuntimeException error) {
            return handleFailure(task, null, null, Texts.truncate(rootMessage(error), 2000));
        }
        String framework = runtime.framework();
        return withGate(executeAttempt(task, runtime, framework))
                .flatMap(outcome -> outcome.success()
                        ? onSucceeded(task, outcome)
                        : onFailed(task, outcome));
    }

    private Mono<AttemptOutcome> executeAttempt(AgentTask task, AgentRuntime runtime, String framework) {
        Instant now = Instant.now(clock);
        AgentRun run = new AgentRun(
                Ids.newId("run"),
                task.taskId(),
                task.agentId(),
                task.botId(),
                task.userId(),
                RunStatus.RUNNING,
                framework,
                task.attempts(),
                null,
                null,
                Map.of(),
                Map.of(),
                now,
                null);
        activeRuns.register(task.taskId(), run.runId(), framework, now);
        return runRepository.create(run)
                .flatMap(created -> eventPublisher.emit(task, created.runId(),
                                PlatformEventType.RUN_STARTED, TaskPayloads.lifecycle(task))
                        .then(contextFactory.create(task, created.runId(), framework))
                        .flatMap(context -> streamAttempt(task, created, runtime, context,
                                usageOf(context))))
                .onErrorResume(error -> Mono.just(AttemptOutcome.failed(run,
                        Texts.truncate(rootMessage(error), 2000), Map.of())))
                .doOnSubscribe(subscription -> activeRuns.attach(run.runId(), subscription))
                .doFinally(signal -> activeRuns.remove(run.runId()));
    }

    private Mono<AttemptOutcome> streamAttempt(AgentTask task, AgentRun run, AgentRuntime runtime,
            AgentExecutionContext context, Map<String, Object> usage) {
        AtomicReference<Object> result = new AtomicReference<>();
        AtomicReference<String> failure = new AtomicReference<>();
        AtomicReference<RunCheckpoint> checkpoint = new AtomicReference<>();
        AtomicBoolean terminalSeen = new AtomicBoolean(false);
        AtomicReference<TokenUsage> tokens = new AtomicReference<>();
        AtomicInteger modelCalls = new AtomicInteger();
        Flux<AgentRuntimeEvent> stream = runtime.stream(context).timeout(runTimeout());
        return stream
                .concatMap(event -> onRuntimeEvent(event, task, run.runId(), checkpoint, result,
                        failure, terminalSeen, tokens, modelCalls))
                .then(Mono.fromSupplier(() -> outcomeOf(run, result, failure, terminalSeen, usage,
                        tokens.get(), modelCalls.get())))
                .onErrorResume(error -> Mono.just(AttemptOutcome.failed(run,
                        Texts.truncate(rootMessage(error), 2000), usage)));
    }

    /** Context token/recall metrics become the run usage, so prompt growth is observable. */
    private static Map<String, Object> usageOf(AgentExecutionContext context) {
        Object metrics = context.metadata().get("contextMetrics");
        if (!(metrics instanceof Map<?, ?> map) || map.isEmpty()) {
            return Map.of();
        }
        Map<String, Object> usage = new LinkedHashMap<>();
        map.forEach((key, value) -> usage.put(String.valueOf(key), value));
        return Map.copyOf(usage);
    }

    private Mono<Void> onRuntimeEvent(AgentRuntimeEvent event, AgentTask task, String runId,
            AtomicReference<RunCheckpoint> checkpoint, AtomicReference<Object> result,
            AtomicReference<String> failure, AtomicBoolean terminalSeen,
            AtomicReference<TokenUsage> tokens, AtomicInteger modelCalls) {
        if (event instanceof AgentRuntimeEvent.UsageReported reported) {
            TokenUsage next = reported.usage();
            tokens.updateAndGet(current -> current == null ? next : current.plus(next));
            modelCalls.incrementAndGet();
            if (usageRecorder != null) {
                usageRecorder.aggregateOnly(next);
            }
            return eventPublisher.emit(task, runId, PlatformEventType.TOKEN_USAGE,
                    next.toPayload());
        }
        if (event instanceof AgentRuntimeEvent.Completed completed) {
            terminalSeen.set(true);
            result.set(completed.result());
            return Mono.empty();
        }
        if (event instanceof AgentRuntimeEvent.Failed failed) {
            terminalSeen.set(true);
            failure.set(Texts.isBlank(failed.error()) ? "agent run failed" : failed.error());
            return Mono.empty();
        }
        if (event instanceof AgentRuntimeEvent.ToolCompleted completed) {
            return persistCheckpoint(task, runId, completed, checkpoint)
                    .then(eventPublisher.publishRuntime(event, task, runId));
        }
        return eventPublisher.publishRuntime(event, task, runId);
    }

    /**
     * Persists a checkpoint after every completed tool step and updates the run document, so
     * recovery resumes from the last completed step instead of replaying the whole prompt.
     */
    private Mono<Void> persistCheckpoint(AgentTask task, String runId,
            AgentRuntimeEvent.ToolCompleted completed, AtomicReference<RunCheckpoint> checkpointRef) {
        Instant now = Instant.now(clock);
        RunCheckpoint previous = checkpointRef.get();
        List<String> completedSteps = new ArrayList<>(
                previous == null ? List.of() : previous.completedSteps());
        String label = completed.toolName() + (Texts.isBlank(completed.toolCallId())
                ? "" : ":" + completed.toolCallId());
        completedSteps.add(label);
        Map<String, Object> state = new LinkedHashMap<>();
        state.put("lastTool", completed.toolName());
        state.put("durationMs", completed.durationMs());
        state.put("result", completed.result());
        RunCheckpoint snapshot = new RunCheckpoint(
                Ids.newId("ckpt"),
                task.taskId(),
                runId,
                previous == null ? 1 : previous.stepIndex() + 1,
                completedSteps,
                null,
                null,
                state,
                now,
                now);
        return checkpointRepository.save(snapshot)
                .doOnNext(saved -> checkpointRef.set(saved))
                .then(runRepository.updateCheckpoint(runId, TaskPayloads.checkpointHint(snapshot), now))
                .onErrorResume(error -> {
                    log.warn("Failed to persist checkpoint for run {}: {}", runId, error.toString());
                    return Mono.empty();
                })
                .then();
    }

    private AttemptOutcome outcomeOf(AgentRun run, AtomicReference<Object> result,
            AtomicReference<String> failure, AtomicBoolean terminalSeen,
            Map<String, Object> usage, TokenUsage tokens, int modelCalls) {
        Map<String, Object> merged = mergeUsage(usage, tokens, modelCalls);
        if (!Texts.isBlank(failure.get())) {
            return AttemptOutcome.failed(run, failure.get(), merged);
        }
        if (!terminalSeen.get()) {
            return AttemptOutcome.failed(run, "runtime stream completed without a terminal event",
                    merged);
        }
        return AttemptOutcome.succeeded(run, render(result.get()), merged);
    }

    /**
     * Context metrics and model token usage end up in the same run usage map, so one call
     * (GET /v1/tasks/{id}/runs) exposes prompt budget, recall metrics and billing numbers.
     */
    private static Map<String, Object> mergeUsage(Map<String, Object> usage, TokenUsage tokens,
            int modelCalls) {
        Map<String, Object> merged = new LinkedHashMap<>();
        if (usage != null) {
            merged.putAll(usage);
        }
        if (tokens != null) {
            merged.put("tokens", tokens.toPayload());
            merged.put("promptTokens", tokens.promptTokens());
            merged.put("completionTokens", tokens.completionTokens());
            merged.put("totalTokens", tokens.totalTokens());
            merged.put("cachedTokens", tokens.cachedTokens());
            merged.put("cacheHitRate", Math.round(tokens.cacheHitRate() * 10000d) / 10000d);
            merged.put("modelCalls", modelCalls);
            merged.put("estimatedTokens", tokens.estimated());
        }
        return Map.copyOf(merged);
    }

    private Mono<Void> onSucceeded(AgentTask task, AttemptOutcome outcome) {
        Instant now = Instant.now(clock);
        String output = outcome.output() == null ? "" : outcome.output();
        String summary = Texts.isBlank(output) ? "Task completed" : Texts.truncate(output, 2000);
        String runId = outcome.run().runId();
        return completeRun(runId, RunStatus.COMPLETED, output, null, outcome.usage(), now)
                .then(taskRepository.markSucceeded(task.taskId(), summary, now))
                .then(eventPublisher.emit(task, runId, PlatformEventType.RUN_COMPLETED,
                        TaskPayloads.payload(
                                EventPayloadKeys.RESULT, output,
                                EventPayloadKeys.RESULT_SUMMARY, summary,
                                EventPayloadKeys.ATTEMPT, task.attempts())))
                .then(eventPublisher.emit(task, runId, PlatformEventType.TASK_STATUS_CHANGED,
                        TaskPayloads.status(task, "RUNNING", "SUCCEEDED", "agent run completed")))
                .then(eventPublisher.emit(task, runId, PlatformEventType.TASK_COMPLETED,
                        TaskPayloads.completed(task, summary, output)))
                .then(eventPublisher.emit(task, runId, PlatformEventType.MEMORY_EXTRACT_REQUESTED,
                        TaskPayloads.memoryExtraction(task, summary, output)))
                .then(Mono.defer(() -> notifyParent(task)));
    }

    private Mono<Void> onFailed(AgentTask task, AttemptOutcome outcome) {
        String message = Texts.isBlank(outcome.error()) ? "agent run failed" : outcome.error();
        return handleFailure(task, outcome.run().runId(), outcome.run().framework(), message,
                outcome.usage());
    }

    private Mono<Void> handleFailure(AgentTask task, String runId, String framework, String message) {
        return handleFailure(task, runId, framework, message, Map.of());
    }

    private Mono<Void> handleFailure(AgentTask task, String runId, String framework, String message,
            Map<String, Object> usage) {
        Instant now = Instant.now(clock);
        int attempts = task.attempts();
        int maxAttempts = Math.max(1, task.maxAttempts());
        Mono<Void> runCompletion = runId == null
                ? Mono.empty()
                : completeRun(runId, RunStatus.FAILED, null, message, usage, now);
        if (attempts >= maxAttempts) {
            return runCompletion
                    .then(taskRepository.markFailed(task.taskId(), message, now))
                    .then(eventPublisher.emit(task, runId, PlatformEventType.TASK_STATUS_CHANGED,
                            TaskPayloads.status(task, "RUNNING", "FAILED", message)))
                    .then(eventPublisher.emit(task, runId, PlatformEventType.TASK_FAILED,
                            TaskPayloads.failed(task, message)))
                    .then(Mono.defer(() -> notifyParent(task)));
        }
        Duration delay = backoffDelay(attempts);
        return runCompletion
                .then(taskRepository.prepareRetry(task.taskId(), message, now))
                .then(eventPublisher.emit(task, runId, PlatformEventType.TASK_STATUS_CHANGED,
                        TaskPayloads.status(task, "RUNNING", "RETRYING", message)))
                .then(eventPublisher.emit(task, runId, PlatformEventType.TASK_RETRYING,
                        TaskPayloads.retrying(message, attempts + 1)))
                .then(Mono.delay(delay).then(Mono.defer(() -> requeue(task.taskId()))));
    }

    private Mono<Void> completeRun(String runId, RunStatus status, String output, String error,
            Map<String, Object> usage, Instant now) {
        return runRepository.complete(runId, status, output, error,
                        usage == null ? Map.of() : usage, now)
                .onErrorResume(error2 -> {
                    log.warn("Unable to complete run {}: {}", runId, error2.toString());
                    return Mono.empty();
                })
                .then();
    }

    private Mono<Void> requeue(String taskId) {
        if (properties.getTask().isQueueEnabled()) {
            return queue.enqueue(taskId);
        }
        return Mono.defer(() -> dispatch(taskId));
    }

    private Mono<Void> cancelActiveRun(ActiveRunRegistry.ActiveRun run, Instant now) {
        return Mono.defer(() -> {
                    AgentRuntime runtime = runtimeRegistry.find(run.framework()).orElse(null);
                    if (runtime == null) {
                        return Mono.empty();
                    }
                    return runtime.cancel(run.runId())
                            .onErrorResume(error -> {
                                log.warn("Runtime cancel failed for run {}: {}", run.runId(),
                                        error.toString());
                                return Mono.empty();
                            });
                })
                .then(Mono.fromRunnable(() -> activeRuns.cancelLocal(run.runId())))
                .then(completeRun(run.runId(), RunStatus.CANCELLED, null, "cancelled", Map.of(),
                        now))
                .doFinally(signal -> activeRuns.remove(run.runId()))
                .then();
    }

    private AgentRuntime resolveRuntime(String framework) {
        try {
            return Texts.isBlank(framework)
                    ? runtimeRegistry.defaultRuntime()
                    : runtimeRegistry.get(framework);
        } catch (RuntimeException error) {
            throw new RuntimeExecutionException("No agent runtime available for framework '"
                    + framework + "': " + rootMessage(error), error);
        }
    }

    private Mono<Void> notifyParent(AgentTask task) {
        if (Texts.isBlank(task.parentTaskId()) || taskService == null) {
            return Mono.empty();
        }
        return Mono.defer(() -> taskService.onChildCompleted(task.parentTaskId()))
                .onErrorResume(error -> {
                    log.warn("Failed to notify parent {} of child {}: {}", task.parentTaskId(),
                            task.taskId(), error.toString());
                    return Mono.empty();
                });
    }

    private <T> Mono<T> withGate(Mono<T> work) {
        AtomicBoolean acquired = new AtomicBoolean(false);
        return gate.acquire()
                .doOnSuccess(ignored -> acquired.set(true))
                .then(work)
                .doFinally(signal -> {
                    if (acquired.get()) {
                        gate.release();
                    }
                });
    }

    private Duration leaseDuration() {
        Duration configured = properties.getTask().getLeaseDuration();
        return configured == null || configured.isNegative() || configured.isZero()
                ? DEFAULT_LEASE : configured;
    }

    private Duration runTimeout() {
        Duration configured = properties.getAgent().getRunTimeout();
        return configured == null || configured.isNegative() || configured.isZero()
                ? DEFAULT_RUN_TIMEOUT : configured;
    }

    /** Exponential backoff: base * 2^(attempt-1), capped at ten minutes. */
    Duration backoffDelay(int attempt) {
        Duration base = properties.getTask().getRetryBackoff();
        if (base == null || base.isNegative() || base.isZero()) {
            base = Duration.ofMillis(1);
        }
        int exponent = Math.min(20, Math.max(0, attempt - 1));
        Duration delay = base.multipliedBy(1L << exponent);
        return delay.compareTo(MAX_RETRY_DELAY) > 0 ? MAX_RETRY_DELAY : delay;
    }

    private static String render(Object result) {
        if (result == null) {
            return "";
        }
        if (result instanceof String text) {
            return text;
        }
        try {
            return JsonUtils.write(result);
        } catch (RuntimeException error) {
            return String.valueOf(result);
        }
    }

    static String rootMessage(Throwable error) {
        Throwable current = error;
        String message = null;
        while (current != null) {
            if (current.getMessage() != null && !current.getMessage().isBlank()) {
                message = current.getMessage();
            }
            current = current.getCause();
        }
        return message == null ? error.getClass().getSimpleName() : message;
    }

    /** Result of one execution attempt, before task/run terminal bookkeeping. */
    record AttemptOutcome(AgentRun run, String output, String error, Map<String, Object> usage) {

        AttemptOutcome {
            usage = usage == null ? Map.of() : Map.copyOf(usage);
        }

        boolean success() {
            return error == null;
        }

        static AttemptOutcome succeeded(AgentRun run, String output, Map<String, Object> usage) {
            return new AttemptOutcome(run, output, null, usage);
        }

        static AttemptOutcome failed(AgentRun run, String error, Map<String, Object> usage) {
            return new AttemptOutcome(run, null,
                    Texts.isBlank(error) ? "agent run failed" : error, usage);
        }
    }
}