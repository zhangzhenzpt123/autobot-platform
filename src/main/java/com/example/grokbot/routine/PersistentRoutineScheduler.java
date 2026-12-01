package com.example.grokbot.routine;

import com.example.grokbot.common.error.InvalidRequestException;
import com.example.grokbot.common.error.NotFoundException;
import com.example.grokbot.common.util.Ids;
import com.example.grokbot.infrastructure.config.AutoBotProperties;
import com.example.grokbot.infrastructure.coordination.DistributedLock;
import com.example.grokbot.routine.domain.RoutineDefinition;
import com.example.grokbot.routine.repository.RoutineMaintenanceRepository;
import com.example.grokbot.routine.repository.RoutineRepository;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Mono;

/**
 * Database backed routine scheduler. Definitions and the next fire time are persisted, so a JVM
 * restart never loses an automation. Multi pod runs are protected by a distributed lock (when
 * available) plus the atomic {@code markTriggered} CAS in the repository.
 */
@Component
public class PersistentRoutineScheduler implements RoutineScheduler {

    private static final Logger log = LoggerFactory.getLogger(PersistentRoutineScheduler.class);
    private static final Duration LOCK_TTL = Duration.ofSeconds(30);
    private static final String LOCK_KEY = "grokbot:routine:trigger";

    private final RoutineRepository routineRepository;
    private final TriggerEngine triggerEngine;
    private final RoutineRunner routineRunner;
    private final Optional<DistributedLock> distributedLock;
    private final AutoBotProperties properties;
    private final Optional<Clock> clock;
    private final AtomicBoolean localGuard = new AtomicBoolean(false);

    public PersistentRoutineScheduler(RoutineRepository routineRepository, TriggerEngine triggerEngine,
            RoutineRunner routineRunner, Optional<DistributedLock> distributedLock,
            AutoBotProperties properties, Optional<Clock> clock) {
        this.routineRepository = routineRepository;
        this.triggerEngine = triggerEngine;
        this.routineRunner = routineRunner;
        this.distributedLock = distributedLock;
        this.properties = properties;
        this.clock = clock;
    }

    @Override
    public Mono<Void> schedule(RoutineDefinition routine) {
        return Mono.defer(() -> {
            if (routine == null) {
                return Mono.error(new InvalidRequestException("routine definition is required"));
            }
            if (routine.userId() == null || routine.userId().isBlank()) {
                return Mono.error(new InvalidRequestException("routine userId is required"));
            }
            if (routine.triggerType() == null) {
                return Mono.error(new InvalidRequestException("routine triggerType is required"));
            }
            if (!triggerEngine.isValid(routine)) {
                return Mono.error(new InvalidRequestException(
                        "invalid trigger expression for " + routine.triggerType() + ": "
                                + routine.triggerExpression()));
            }
            Instant now = now();
            String routineId = routine.routineId() == null || routine.routineId().isBlank()
                    ? Ids.newId("rt") : routine.routineId();
            RoutineDefinition prepared = copy(routine, routineId, routine.enabled(),
                    triggerEngine.nextFireTime(routine, now),
                    routine.createdAt() == null ? now : routine.createdAt(), now);
            return routineRepository.save(prepared).then();
        });
    }

    @Override
    public Mono<Void> pause(String routineId) {
        return routineRepository.setEnabled(routineId, false, now()).then();
    }

    @Override
    public Mono<Void> resume(String routineId) {
        return routineRepository.findById(routineId)
                .switchIfEmpty(Mono.error(new NotFoundException("routine", routineId)))
                .flatMap(routine -> {
                    if (!triggerEngine.isValid(routine)) {
                        return Mono.error(new InvalidRequestException(
                                "invalid trigger expression: " + routine.triggerExpression()));
                    }
                    Instant now = now();
                    RoutineDefinition resumed = copy(routine, routine.routineId(), true,
                            triggerEngine.nextFireTime(routine, now), routine.createdAt(), now);
                    return routineRepository.save(resumed).then();
                });
    }

    @Override
    public Mono<Void> delete(String routineId) {
        return routineRepository.findById(routineId)
                .switchIfEmpty(Mono.error(new NotFoundException("routine", routineId)))
                .flatMap(routine -> {
                    if (routineRepository instanceof RoutineMaintenanceRepository maintenance) {
                        return maintenance.deleteById(routineId).then();
                    }
                    // Soft delete fallback: disable and clear the next fire time.
                    Instant now = now();
                    return routineRepository.save(copy(routine, routineId, false, null,
                            routine.createdAt(), now)).then();
                });
    }

    @Override
    public Mono<Integer> refresh() {
        Instant now = now();
        return routineRepository.findEnabled(1_000)
                .concatMap(routine -> {
                    Instant next = triggerEngine.nextFireTime(routine, now);
                    if (Objects.equals(next, routine.nextTriggerAt())) {
                        return Mono.just(0);
                    }
                    return routineRepository.save(copy(routine, routine.routineId(), routine.enabled(),
                            next, routine.createdAt(), now)).thenReturn(1);
                })
                .reduce(0, Integer::sum);
    }

    @Override
    public Mono<Integer> triggerDue(int batchSize) {
        Mono<Integer> work = Mono.defer(() -> {
            if (!localGuard.compareAndSet(false, true)) {
                return Mono.just(0);
            }
            return doTriggerDue(batchSize).doFinally(signal -> localGuard.set(false));
        });
        if (distributedLock.isEmpty()) {
            return work;
        }
        return distributedLock.get()
                .withLock(LOCK_KEY, LOCK_TTL, work)
                .switchIfEmpty(Mono.just(0));
    }

    private Mono<Integer> doTriggerDue(int batchSize) {
        Instant now = now();
        int effectiveBatch = batchSize <= 0 ? properties.getRoutine().getBatchSize() : batchSize;
        return routineRepository.findDue(now, Math.max(1, effectiveBatch))
                .concatMap(routine -> fire(routine, now))
                .reduce(0, Integer::sum);
    }

    private Mono<Integer> fire(RoutineDefinition routine, Instant now) {
        if (routine == null || routine.routineId() == null || routine.routineId().isBlank()) {
            return Mono.just(0);
        }
        if (!triggerEngine.isValid(routine)) {
            log.warn("Disabling routine {}: invalid trigger expression '{}'", routine.routineId(),
                    routine.triggerExpression());
            return routineRepository.setEnabled(routine.routineId(), false, now).thenReturn(0);
        }
        Instant scheduledAt = routine.nextTriggerAt() == null ? now : routine.nextTriggerAt();
        Instant next = triggerEngine.nextFireTime(routine, scheduledAt);
        if (next == null) {
            next = triggerEngine.nextFireTime(routine, now);
        }
        if (next == null) {
            return Mono.just(0);
        }
        String trigger = routine.triggerType() == null ? "SCHEDULED" : routine.triggerType().name();
        String idempotencyKey = triggerEngine.idempotencyKey(routine, scheduledAt);
        Instant nextFire = next;
        return routineRepository.markTriggered(routine.routineId(), now, nextFire, now)
                .flatMap(claimed -> {
                    if (!Boolean.TRUE.equals(claimed)) {
                        return Mono.just(0);
                    }
                    return routineRunner.run(routine, trigger, idempotencyKey)
                            .thenReturn(1)
                            .onErrorResume(error -> {
                                log.warn("Routine {} trigger failed: {}", routine.routineId(),
                                        error.getMessage());
                                return Mono.just(1);
                            });
                });
    }

    private static RoutineDefinition copy(RoutineDefinition routine, String routineId, boolean enabled,
            Instant nextTriggerAt, Instant createdAt, Instant updatedAt) {
        return new RoutineDefinition(routineId, routine.userId(), routine.botId(), routine.name(),
                routine.skillId(), routine.triggerType(), routine.triggerExpression(), routine.timezone(),
                routine.input(), enabled, routine.approvalPolicy(), routine.idempotencyKey(),
                routine.lastTriggeredAt(), nextTriggerAt, createdAt, updatedAt);
    }

    private Instant now() {
        return Instant.now(clock.orElse(Clock.systemUTC()));
    }
}
