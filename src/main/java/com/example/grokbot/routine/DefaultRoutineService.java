package com.example.grokbot.routine;

import com.example.grokbot.common.error.InvalidRequestException;
import com.example.grokbot.common.error.NotFoundException;
import com.example.grokbot.common.error.RuntimeExecutionException;
import com.example.grokbot.common.util.Ids;
import com.example.grokbot.routine.domain.RoutineDefinition;
import com.example.grokbot.routine.domain.RoutineRun;
import com.example.grokbot.routine.repository.RoutineRepository;
import com.example.grokbot.routine.repository.RoutineRunRepository;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Mono;

/** Default application service behind the routine REST API. */
@Service
public class DefaultRoutineService implements RoutineService {

    private final RoutineRepository routineRepository;
    private final RoutineRunRepository runRepository;
    private final RoutineScheduler routineScheduler;
    private final TriggerEngine triggerEngine;
    private final RoutineRunner routineRunner;
    private final WebhookTriggerService webhookTriggerService;
    private final Optional<Clock> clock;

    public DefaultRoutineService(RoutineRepository routineRepository, RoutineRunRepository runRepository,
            RoutineScheduler routineScheduler, TriggerEngine triggerEngine, RoutineRunner routineRunner,
            WebhookTriggerService webhookTriggerService, Optional<Clock> clock) {
        this.routineRepository = routineRepository;
        this.runRepository = runRepository;
        this.routineScheduler = routineScheduler;
        this.triggerEngine = triggerEngine;
        this.routineRunner = routineRunner;
        this.webhookTriggerService = webhookTriggerService;
        this.clock = clock;
    }

    @Override
    public Mono<RoutineDefinition> create(String userId, CreateRoutineCommand command) {
        return Mono.defer(() -> {
            if (userId == null || userId.isBlank()) {
                return Mono.error(new InvalidRequestException("userId is required"));
            }
            if (command == null || command.triggerType() == null) {
                return Mono.error(new InvalidRequestException("triggerType is required"));
            }
            Instant now = now();
            String routineId = Ids.newId("rt");
            RoutineDefinition definition = new RoutineDefinition(routineId, userId, command.botId(),
                    command.name() == null || command.name().isBlank() ? "routine" : command.name(),
                    command.skillId(), command.triggerType(), command.triggerExpression(),
                    command.timezone(), command.input(), command.enabled(), command.approvalPolicy(),
                    null, null, null, now, now);
            if (!triggerEngine.isValid(definition)) {
                return Mono.error(new InvalidRequestException("invalid trigger expression: "
                        + command.triggerExpression()));
            }
            return routineScheduler.schedule(definition)
                    .then(Mono.defer(() -> requireRoutine(userId, routineId)));
        });
    }

    @Override
    public Mono<RoutineDefinition> update(String userId, String routineId, RoutineDefinition patch) {
        return Mono.defer(() -> {
            if (patch == null) {
                return Mono.error(new InvalidRequestException("routine patch is required"));
            }
            return requireRoutine(userId, routineId).flatMap(existing -> {
                boolean enabled = patch.enabled() == existing.enabled()
                        ? existing.enabled() : patch.enabled();
                RoutineDefinition candidate = new RoutineDefinition(existing.routineId(),
                        existing.userId(), patch.botId() == null ? existing.botId() : patch.botId(),
                        patch.name() == null || patch.name().isBlank() ? existing.name() : patch.name(),
                        patch.skillId() == null ? existing.skillId() : patch.skillId(),
                        patch.triggerType() == null ? existing.triggerType() : patch.triggerType(),
                        patch.triggerExpression() == null ? existing.triggerExpression()
                                : patch.triggerExpression(),
                        patch.timezone() == null || patch.timezone().isBlank() ? existing.timezone()
                                : patch.timezone(),
                        patch.input().isEmpty() ? existing.input() : patch.input(), enabled,
                        patch.approvalPolicy().isEmpty() ? existing.approvalPolicy()
                                : patch.approvalPolicy(),
                        existing.idempotencyKey(), existing.lastTriggeredAt(), null,
                        existing.createdAt(), now());
                if (!triggerEngine.isValid(candidate)) {
                    return Mono.error(new InvalidRequestException("invalid trigger expression: "
                            + candidate.triggerExpression()));
                }
                Instant next = triggerEngine.nextFireTime(candidate, now());
                RoutineDefinition merged = new RoutineDefinition(candidate.routineId(),
                        candidate.userId(), candidate.botId(), candidate.name(), candidate.skillId(),
                        candidate.triggerType(), candidate.triggerExpression(), candidate.timezone(),
                        candidate.input(), candidate.enabled(), candidate.approvalPolicy(),
                        candidate.idempotencyKey(), candidate.lastTriggeredAt(), next,
                        candidate.createdAt(), candidate.updatedAt());
                return routineRepository.save(merged)
                        .flatMap(saved -> routineScheduler.schedule(saved).thenReturn(saved));
            });
        });
    }

    @Override
    public Mono<RoutineDefinition> get(String userId, String routineId) {
        return requireRoutine(userId, routineId);
    }

    @Override
    public Mono<List<RoutineDefinition>> list(String userId, int limit, int offset) {
        if (userId == null || userId.isBlank()) {
            return Mono.error(new InvalidRequestException("userId is required"));
        }
        return routineRepository.findByUser(userId, limit, offset).collectList();
    }

    @Override
    public Mono<RoutineDefinition> pause(String userId, String routineId) {
        return requireRoutine(userId, routineId)
                .flatMap(routine -> routineScheduler.pause(routineId))
                .then(Mono.defer(() -> requireRoutine(userId, routineId)));
    }

    @Override
    public Mono<RoutineDefinition> resume(String userId, String routineId) {
        return requireRoutine(userId, routineId)
                .flatMap(routine -> routineScheduler.resume(routineId))
                .then(Mono.defer(() -> requireRoutine(userId, routineId)));
    }

    @Override
    public Mono<Void> delete(String userId, String routineId) {
        return requireRoutine(userId, routineId)
                .flatMap(routine -> routineScheduler.delete(routineId));
    }

    @Override
    public Mono<RoutineRun> trigger(String userId, String routineId) {
        return requireRoutine(userId, routineId).flatMap(routine -> {
            String key = "manual:" + routineId + ":" + Ids.newId("trg");
            return routineRunner.run(routine, "MANUAL", key)
                    .flatMap(taskId -> loadRun(taskId, userId));
        });
    }

    @Override
    public Mono<RoutineRun> triggerWebhook(String routineId, String token, Map<String, Object> payload) {
        return webhookTriggerService.trigger(routineId, token, payload)
                .flatMap(taskId -> loadRun(taskId, null));
    }

    @Override
    public Mono<List<RoutineRun>> runs(String userId, String routineId, int limit) {
        return requireRoutine(userId, routineId)
                .flatMapMany(routine -> runRepository.findByRoutine(routineId, limit))
                .filter(run -> run.userId() == null || userId == null || userId.equals(run.userId()))
                .collectList();
    }

    private Mono<RoutineDefinition> requireRoutine(String userId, String routineId) {
        if (routineId == null || routineId.isBlank()) {
            return Mono.error(new InvalidRequestException("routineId is required"));
        }
        return routineRepository.findById(userId, routineId)
                .switchIfEmpty(Mono.error(new NotFoundException("routine", routineId)));
    }

    private Mono<RoutineRun> loadRun(String taskId, String userId) {
        return runRepository.findByTaskId(taskId)
                .filter(run -> userId == null || run.userId() == null || userId.equals(run.userId()))
                .switchIfEmpty(Mono.error(new RuntimeExecutionException(
                        "routine run for task " + taskId + " was not recorded")));
    }

    private Instant now() {
        return Instant.now(clock.orElse(Clock.systemUTC()));
    }
}
