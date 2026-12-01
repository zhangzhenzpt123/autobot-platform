package com.example.grokbot.task;

import com.example.grokbot.agent.repository.AgentRunRepository;
import com.example.grokbot.agent.repository.AgentTaskRepository;
import com.example.grokbot.agent.runtime.AgentRuntime;
import com.example.grokbot.agent.runtime.AgentRuntimeRegistry;
import com.example.grokbot.common.enums.RunStatus;
import com.example.grokbot.infrastructure.config.AutoBotProperties;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import reactor.core.Disposable;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

/**
 * Renews the task lease of every run executing in this JVM ({@code leaseOwner} fencing).
 *
 * <p>When a renewal is rejected (the task was cancelled, claimed by another pod or the lease
 * expired) the local run is aborted: the runtime is asked to cancel, the reactive chain is
 * disposed and the run is marked cancelled. Recovery takes care of the task state.
 */
@Component
public class TaskLeaseHeartbeat {

    private static final Logger log = LoggerFactory.getLogger(TaskLeaseHeartbeat.class);

    private final AgentTaskRepository taskRepository;
    private final AgentRunRepository runRepository;
    private final ActiveRunRegistry activeRuns;
    private final WorkerIdentity workerIdentity;
    private final AgentRuntimeRegistry runtimeRegistry;
    private final AutoBotProperties properties;
    private final Clock clock;

    private volatile Disposable heartbeat;

    public TaskLeaseHeartbeat(AgentTaskRepository taskRepository, AgentRunRepository runRepository,
            ActiveRunRegistry activeRuns, WorkerIdentity workerIdentity,
            AgentRuntimeRegistry runtimeRegistry, AutoBotProperties properties, Clock clock) {
        this.taskRepository = taskRepository;
        this.runRepository = runRepository;
        this.activeRuns = activeRuns;
        this.workerIdentity = workerIdentity;
        this.runtimeRegistry = runtimeRegistry;
        this.properties = properties;
        this.clock = clock;
    }

    @PostConstruct
    public void start() {
        Duration interval = heartbeatInterval();
        heartbeat = Flux.interval(interval, interval)
                .onBackpressureDrop()
                .concatMap(tick -> heartbeatOnce().onErrorResume(error -> {
                    log.warn("Lease heartbeat failed: {}", error.toString());
                    return Mono.just(0);
                }))
                .subscribe();
        log.info("Task lease heartbeat started (interval={})", interval);
    }

    @PreDestroy
    public void stop() {
        Disposable current = heartbeat;
        if (current != null) {
            current.dispose();
        }
    }

    /** Renews every active run once; returns the number of successfully renewed leases. */
    public Mono<Integer> heartbeatOnce() {
        Instant now = Instant.now(clock);
        Instant leaseExpiresAt = now.plus(leaseDuration());
        return Flux.fromIterable(activeRuns.all())
                .concatMap(run -> taskRepository.renewLease(run.taskId(), workerIdentity.workerId(),
                                leaseExpiresAt, now)
                        .flatMap(renewed -> Boolean.TRUE.equals(renewed)
                                ? Mono.just(1)
                                : loseLease(run).thenReturn(0)))
                .reduce(0, Integer::sum);
    }

    private Mono<Void> loseLease(ActiveRunRegistry.ActiveRun run) {
        log.warn("Lease lost for task {} (run {}), aborting local execution",
                run.taskId(), run.runId());
        return Mono.defer(() -> {
                    AgentRuntime runtime = runtimeRegistry.find(run.framework()).orElse(null);
                    return runtime == null ? Mono.empty() : runtime.cancel(run.runId())
                            .onErrorResume(error -> Mono.empty());
                })
                .then(Mono.fromRunnable(() -> activeRuns.cancelLocal(run.runId())))
                .then(runRepository.complete(run.runId(), RunStatus.CANCELLED, null, "lease lost",
                                Map.of(), Instant.now(clock))
                        .onErrorResume(error -> Mono.empty())
                        .then())
                .doFinally(signal -> activeRuns.remove(run.runId()));
    }

    private Duration heartbeatInterval() {
        Duration configured = properties.getTask().getHeartbeatInterval();
        return configured == null || configured.isNegative() || configured.isZero()
                ? Duration.ofSeconds(20) : configured;
    }

    private Duration leaseDuration() {
        Duration configured = properties.getTask().getLeaseDuration();
        return configured == null || configured.isNegative() || configured.isZero()
                ? Duration.ofMinutes(2) : configured;
    }
}
