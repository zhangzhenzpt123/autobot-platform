package com.example.grokbot.routine;

import com.example.grokbot.infrastructure.config.AutoBotProperties;
import jakarta.annotation.PreDestroy;
import java.time.Duration;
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
 * Reactive polling worker that fires due routines. It starts only when
 * {@code grokbot.routine.enabled=true}, honours {@code grokbot.routine.poll-interval} and runs the
 * ticking loop on the bounded elastic scheduler so the WebFlux event loop is never blocked.
 */
@Component
public class RoutineSchedulerWorker {

    private static final Logger log = LoggerFactory.getLogger(RoutineSchedulerWorker.class);
    private static final Duration MIN_INTERVAL = Duration.ofMillis(200);
    private static final Duration DEFAULT_INTERVAL = Duration.ofSeconds(5);

    private final RoutineScheduler routineScheduler;
    private final AutoBotProperties properties;
    private volatile Disposable subscription;

    public RoutineSchedulerWorker(RoutineScheduler routineScheduler, AutoBotProperties properties) {
        this.routineScheduler = routineScheduler;
        this.properties = properties;
    }

    @EventListener(ApplicationReadyEvent.class)
    public void start() {
        if (!properties.getRoutine().isEnabled()) {
            log.info("Routine engine disabled (grokbot.routine.enabled=false)");
            return;
        }
        Duration interval = properties.getRoutine().getPollInterval();
        if (interval == null || interval.isZero() || interval.isNegative()) {
            interval = DEFAULT_INTERVAL;
        }
        if (interval.compareTo(MIN_INTERVAL) < 0) {
            interval = MIN_INTERVAL;
        }
        int batch = properties.getRoutine().getBatchSize() <= 0 ? 20 : properties.getRoutine().getBatchSize();
        Duration poll = interval;
        log.info("Starting routine scheduler worker (poll={}, batch={})", poll, batch);
        subscription = Mono.defer(routineScheduler::refresh)
                .onErrorResume(error -> {
                    log.warn("Routine refresh failed on startup: {}", error.getMessage());
                    return Mono.just(0);
                })
                .thenMany(Flux.interval(poll, poll, Schedulers.boundedElastic()))
                .concatMap(tick -> routineScheduler.triggerDue(batch)
                        .onErrorResume(error -> {
                            log.warn("Routine trigger cycle failed: {}", error.getMessage());
                            return Mono.just(0);
                        }))
                .subscribe(fired -> {
                    if (fired != null && fired > 0) {
                        log.debug("Fired {} routines", fired);
                    }
                }, error -> log.error("Routine scheduler worker stopped unexpectedly", error));
    }

    @PreDestroy
    public void stop() {
        Disposable current = subscription;
        if (current != null) {
            current.dispose();
        }
    }
}
