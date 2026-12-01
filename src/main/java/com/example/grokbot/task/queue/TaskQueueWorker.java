package com.example.grokbot.task.queue;

import com.example.grokbot.infrastructure.config.AutoBotProperties;
import com.example.grokbot.task.TaskDispatcher;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import java.time.Duration;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import reactor.core.Disposable;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;

/**
 * Polls the {@link TaskQueue} and starts the dispatcher for every dequeued task.
 *
 * <p>Each poll takes at most {@code grokbot.agent.max-concurrent-runs} task ids and subscribes to
 * the dispatch pipeline on the bounded elastic scheduler; the dispatch itself is non blocking and
 * is bounded by the dispatcher concurrency gate. Poll cadence is {@code grokbot.task.poll-interval}.
 */
@Component
public class TaskQueueWorker {

    private static final Logger log = LoggerFactory.getLogger(TaskQueueWorker.class);

    private final TaskQueue queue;
    private final TaskDispatcher dispatcher;
    private final AutoBotProperties properties;

    private volatile Disposable polling;

    public TaskQueueWorker(TaskQueue queue, TaskDispatcher dispatcher,
            AutoBotProperties properties) {
        this.queue = queue;
        this.dispatcher = dispatcher;
        this.properties = properties;
    }

    @PostConstruct
    public void start() {
        if (!properties.getTask().isQueueEnabled()) {
            log.info("Task queue worker disabled (grokbot.task.queue-enabled=false)");
            return;
        }
        Duration interval = properties.getTask().getPollInterval();
        if (interval == null || interval.isNegative() || interval.isZero()) {
            interval = Duration.ofMillis(500);
        }
        polling = Flux.interval(Duration.ZERO, interval)
                .onBackpressureDrop()
                .concatMap(tick -> pollOnce().onErrorResume(error -> {
                    log.warn("Task queue poll failed: {}", error.toString());
                    return Mono.just(0);
                }))
                .subscribe();
        log.info("Task queue worker started (queue={}, pollInterval={})", queue.name(), interval);
    }

    @PreDestroy
    public void stop() {
        Disposable current = polling;
        if (current != null) {
            current.dispose();
        }
    }

    /** One poll cycle: dequeue up to a batch and start dispatching each task. */
    public Mono<Integer> pollOnce() {
        int batch = Math.max(1, properties.getAgent().getMaxConcurrentRuns());
        return Flux.range(0, batch)
                .concatMap(index -> queue.dequeue())
                .doOnNext(taskId -> dispatcher.dispatch(taskId)
                        .subscribeOn(Schedulers.boundedElastic())
                        .subscribe(null, error ->
                                log.warn("Dispatch failed for task {}: {}", taskId, error.toString())))
                .count()
                .map(Long::intValue);
    }

    public boolean running() {
        return polling != null && !polling.isDisposed();
    }
}
