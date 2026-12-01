package com.example.grokbot.task;

import com.example.grokbot.agent.domain.AgentTask;
import com.example.grokbot.agent.repository.AgentRunRepository;
import com.example.grokbot.agent.repository.AgentTaskRepository;
import com.example.grokbot.agent.repository.RunCheckpointRepository;
import com.example.grokbot.common.enums.PlatformEventType;
import com.example.grokbot.common.enums.RunStatus;
import com.example.grokbot.common.util.Texts;
import com.example.grokbot.infrastructure.config.AutoBotProperties;
import com.example.grokbot.task.queue.TaskQueue;
import com.example.grokbot.task.support.RuntimeEventPublisher;
import com.example.grokbot.task.support.TaskPayloads;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import reactor.core.Disposable;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;

/**
 * Lease based recovery of the task runtime.
 *
 * <p>Startup and periodic scans find {@code RUNNING} tasks whose lease expired
 * ({@link AgentTaskRepository#findStaleRunning}), turn them back into {@code RETRYING} (or
 * {@code FAILED} when attempts are exhausted) and re-queue them. The next run resumes from the
 * latest {@link com.example.grokbot.agent.domain.RunCheckpoint} through
 * {@link TaskExecutionContextFactory}, so completed tool steps are not replayed.
 *
 * <p>It also re-queues orphaned {@code QUEUED} tasks that were lost between enqueue and claim
 * (single pod queue) and enforces the startup rule "stale RUNNING tasks become RETRYING".
 */
@Component
public class TaskRecoveryService {

    private static final Logger log = LoggerFactory.getLogger(TaskRecoveryService.class);

    private final AgentTaskRepository taskRepository;
    private final AgentRunRepository runRepository;
    private final RunCheckpointRepository checkpointRepository;
    private final TaskQueue queue;
    private final TaskDispatcher dispatcher;
    private final RuntimeEventPublisher eventPublisher;
    private final AutoBotProperties properties;
    private final Clock clock;

    private volatile Disposable recoveryLoop;

    public TaskRecoveryService(AgentTaskRepository taskRepository,
            AgentRunRepository runRepository,
            RunCheckpointRepository checkpointRepository,
            TaskQueue queue,
            TaskDispatcher dispatcher,
            RuntimeEventPublisher eventPublisher,
            AutoBotProperties properties,
            Clock clock) {
        this.taskRepository = taskRepository;
        this.runRepository = runRepository;
        this.checkpointRepository = checkpointRepository;
        this.queue = queue;
        this.dispatcher = dispatcher;
        this.eventPublisher = eventPublisher;
        this.properties = properties;
        this.clock = clock;
    }

    @EventListener(ApplicationReadyEvent.class)
    public void onApplicationReady() {
        Mono.defer(this::recoverOnStartup).subscribe(
                recovered -> log.info("Startup task recovery processed {} task(s)", recovered),
                error -> log.warn("Startup task recovery failed: {}", error.toString()));
        Duration interval = recoveryInterval();
        recoveryLoop = Flux.interval(interval, interval)
                .onBackpressureDrop()
                .concatMap(tick -> recoverOnce().onErrorResume(error -> {
                    log.warn("Periodic task recovery failed: {}", error.toString());
                    return Mono.just(0);
                }))
                .subscribe();
        log.info("Task recovery loop started (interval={})", interval);
    }

    @PreDestroy
    public void stop() {
        Disposable current = recoveryLoop;
        if (current != null) {
            current.dispose();
        }
    }

    /** Startup recovery: stale RUNNING tasks are marked RETRYING, orphaned QUEUED tasks re-queued. */
    public Mono<Integer> recoverOnStartup() {
        return recoverOnce();
    }

    /** One recovery pass: stale running tasks first, then orphaned queued tasks. */
    public Mono<Integer> recoverOnce() {
        return recoverStaleRunning()
                .flatMap(stale -> requeueQueued().map(queued -> stale + queued));
    }

    /** Scans and repairs stale {@code RUNNING} tasks with an expired lease. */
    public Mono<Integer> recoverStaleRunning() {
        Instant now = Instant.now(clock);
        return taskRepository.findStaleRunning(now, batchSize())
                .concatMap(task -> recoverStaleTask(task, now).thenReturn(1))
                .reduce(0, Integer::sum);
    }

    /** Re-enqueues or re-dispatches {@code QUEUED} tasks that are not moving. */
    public Mono<Integer> requeueQueued() {
        return taskRepository.findQueued(batchSize())
                .concatMap(task -> route(task.taskId()).thenReturn(1))
                .reduce(0, Integer::sum);
    }

    private Mono<Void> recoverStaleTask(AgentTask task, Instant now) {
        return failZombieRuns(task.taskId(), now)
                .then(checkpointRepository.findLatestByTask(task.taskId())
                        .map(checkpoint -> checkpoint.stepIndex())
                        .defaultIfEmpty(-1)
                        .flatMap(resumeStep -> {
                            if (resumeStep >= 0) {
                                log.info("Recovering task {} from checkpoint step {}", task.taskId(),
                                        resumeStep);
                            }
                            String error = "lease expired, task recovered";
                            int attempts = task.attempts();
                            int maxAttempts = Math.max(1, task.maxAttempts());
                            if (attempts >= maxAttempts) {
                                return taskRepository.markFailed(task.taskId(),
                                                error + " (max attempts reached)", now)
                                        .then(eventPublisher.emit(task, null,
                                                PlatformEventType.TASK_FAILED,
                                                TaskPayloads.failed(task,
                                                        error + " (max attempts reached)")))
                                        .then();
                            }
                            return taskRepository.prepareRetry(task.taskId(), error, now)
                                    .then(eventPublisher.emit(task, null,
                                            PlatformEventType.TASK_RETRYING,
                                            TaskPayloads.retrying(error, attempts + 1)))
                                    .then(route(task.taskId()));
                        }));
    }

    /** A crashed run cannot stay RUNNING forever; mark it failed so the run history is truthful. */
    private Mono<Void> failZombieRuns(String taskId, Instant now) {
        return runRepository.findByTask(taskId)
                .filter(run -> run.status() == RunStatus.RUNNING)
                .concatMap(run -> runRepository.complete(run.runId(), RunStatus.FAILED, null,
                                "lease expired", java.util.Map.of(), now)
                        .onErrorResume(error -> Mono.empty())
                        .then())
                .then();
    }

    private Mono<Void> route(String taskId) {
        if (properties.getTask().isQueueEnabled()) {
            return queue.enqueue(taskId);
        }
        return Mono.fromRunnable(() -> dispatcher.dispatch(taskId)
                .subscribeOn(Schedulers.boundedElastic())
                .subscribe(null, error -> log.warn(
                        "Recovery dispatch failed for task {}: {}", taskId, error.toString())));
    }

    private int batchSize() {
        return Math.max(1, properties.getAgent().getMaxConcurrentRuns());
    }

    private Duration recoveryInterval() {
        Duration configured = properties.getTask().getHeartbeatInterval();
        Duration minimum = Duration.ofSeconds(5);
        if (configured == null || configured.isNegative() || configured.isZero()) {
            return minimum;
        }
        return configured.compareTo(minimum) < 0 ? minimum : configured;
    }

    /** Visible for diagnostics: true when the periodic recovery loop is alive. */
    public boolean running() {
        return recoveryLoop != null && !recoveryLoop.isDisposed();
    }

    static boolean isActive(AgentTask task) {
        return task != null && task.status() != null && !task.status().isTerminal()
                && !Texts.isBlank(task.taskId());
    }
}
