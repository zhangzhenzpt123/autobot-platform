package com.example.grokbot.routine;

import com.example.grokbot.agent.domain.AgentTask;
import com.example.grokbot.common.enums.PlatformEventType;
import com.example.grokbot.common.enums.TaskPriority;
import com.example.grokbot.common.error.ConflictException;
import com.example.grokbot.common.error.InvalidRequestException;
import com.example.grokbot.common.error.RuntimeExecutionException;
import com.example.grokbot.common.util.JsonUtils;
import com.example.grokbot.event.EventPayloadKeys;
import com.example.grokbot.event.PlatformEventService;
import com.example.grokbot.event.domain.PlatformEvent;
import com.example.grokbot.routine.domain.RoutineDefinition;
import com.example.grokbot.routine.domain.RoutineRun;
import com.example.grokbot.routine.repository.RoutineRunIdempotencyRepository;
import com.example.grokbot.routine.repository.RoutineRunRepository;
import com.example.grokbot.skill.SkillExecutor;
import com.example.grokbot.task.TaskService;
import com.example.grokbot.task.domain.SubmitTaskCommand;
import java.time.Clock;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Mono;

/**
 * Turns a triggered routine into a durable task. Execution is idempotent: the {@link RoutineRun} is
 * reserved with a deterministic id before the task is submitted, and the task runtime receives the
 * same idempotency key so a retried trigger never creates a second task.
 */
@Component
public class DefaultRoutineRunner implements RoutineRunner {

    private static final Logger log = LoggerFactory.getLogger(DefaultRoutineRunner.class);

    private final RoutineRunRepository runRepository;
    private final RoutineRunIdempotencyRepository idempotencyRepository;
    private final Optional<TaskService> taskService;
    private final Optional<SkillExecutor> skillExecutor;
    private final Optional<PlatformEventService> events;
    private final Optional<Clock> clock;

    public DefaultRoutineRunner(RoutineRunRepository runRepository,
            RoutineRunIdempotencyRepository idempotencyRepository, Optional<TaskService> taskService,
            Optional<SkillExecutor> skillExecutor, Optional<PlatformEventService> events,
            Optional<Clock> clock) {
        this.runRepository = runRepository;
        this.idempotencyRepository = idempotencyRepository;
        this.taskService = taskService;
        this.skillExecutor = skillExecutor;
        this.events = events;
        this.clock = clock;
    }

    @Override
    public Mono<String> run(RoutineDefinition routine, String trigger, String idempotencyKey) {
        return Mono.defer(() -> {
            if (routine == null || routine.routineId() == null || routine.routineId().isBlank()) {
                return Mono.error(new InvalidRequestException("routineId is required to run a routine"));
            }
            if (routine.userId() == null || routine.userId().isBlank()) {
                return Mono.error(new InvalidRequestException("routine userId is required"));
            }
            Instant now = now();
            String key = idempotencyKey == null || idempotencyKey.isBlank()
                    ? routine.routineId() + ":" + trigger + ":" + now.toEpochMilli()
                    : idempotencyKey;
            String runId = "rr_" + RoutineDigests.sha256Hex(routine.routineId() + ":" + key)
                    .substring(0, 32);
            return idempotencyRepository.findByIdempotencyKey(key)
                    .flatMap(existing -> existingRun(existing))
                    .switchIfEmpty(Mono.defer(() -> reserveAndSubmit(routine, trigger, key, runId, now)));
        });
    }

    private Mono<String> existingRun(RoutineRun existing) {
        if (existing.taskId() != null && !existing.taskId().isBlank()) {
            return Mono.just(existing.taskId());
        }
        return Mono.error(new ConflictException("routine run " + existing.routineRunId()
                + " already exists without a task (trigger in progress)"));
    }

    private Mono<String> reserveAndSubmit(RoutineDefinition routine, String trigger, String key,
            String runId, Instant now) {
        RoutineRun run = new RoutineRun(runId, routine.routineId(), routine.userId(), routine.botId(),
                trigger, key, null, "STARTED", null, routine.input(), now, null);
        return idempotencyRepository.reserve(run).flatMap(reserved -> {
            if (!Boolean.TRUE.equals(reserved)) {
                return idempotencyRepository.findByIdempotencyKey(key)
                        .flatMap(this::existingRun)
                        .switchIfEmpty(Mono.error(new ConflictException(
                                "routine run for key " + key + " was reserved concurrently")));
            }
            return renderGoal(routine)
                    .flatMap(goal -> submitTask(routine, trigger, key, goal))
                    .flatMap(taskId -> runRepository
                            .markCompleted(runId, "SUBMITTED", taskId, null, now())
                            .then(emitTriggered(routine, trigger, key, taskId))
                            .thenReturn(taskId))
                    .onErrorResume(error -> {
                        log.warn("Routine {} failed to dispatch: {}", routine.routineId(), error.getMessage());
                        return runRepository
                                .markCompleted(runId, "FAILED", null, error.getMessage(), now())
                                .then(Mono.error(new RuntimeExecutionException(
                                        "routine dispatch failed: " + error.getMessage(), error)));
                    });
        });
    }

    private Mono<String> renderGoal(RoutineDefinition routine) {
        String fallback = defaultGoal(routine);
        if (skillExecutor.isEmpty() || routine.skillId() == null || routine.skillId().isBlank()) {
            return Mono.just(fallback);
        }
        SkillExecutor executor = skillExecutor.get();
        return executor.execute(new SkillExecutor.SkillExecutionCommand(routine.userId(),
                        routine.botId(), routine.skillId(), null, routine.input()))
                .map(result -> result.goal() == null || result.goal().isBlank() ? fallback : result.goal())
                .onErrorResume(error -> {
                    log.warn("Skill {} rendering failed for routine {}, using fallback goal: {}",
                            routine.skillId(), routine.routineId(), error.getMessage());
                    return Mono.just(fallback);
                });
    }

    private static String defaultGoal(RoutineDefinition routine) {
        for (String key : List.of("prompt", "goal", "content", "message")) {
            Object value = routine.input().get(key);
            if (value != null && !String.valueOf(value).isBlank()) {
                return String.valueOf(value).strip();
            }
        }
        StringBuilder builder = new StringBuilder("Execute routine '")
                .append(routine.name() == null || routine.name().isBlank()
                        ? routine.routineId() : routine.name())
                .append("'");
        if (routine.skillId() != null && !routine.skillId().isBlank()) {
            builder.append(" using skill ").append(routine.skillId());
        }
        if (!routine.input().isEmpty()) {
            builder.append(" with input ").append(JsonUtils.write(routine.input()));
        }
        return builder.toString();
    }

    private Mono<String> submitTask(RoutineDefinition routine, String trigger, String key, String goal) {
        if (taskService.isEmpty()) {
            return Mono.error(new RuntimeExecutionException(
                    "task service is unavailable: routine cannot be dispatched"));
        }
        Map<String, Object> context = new LinkedHashMap<>();
        context.put("routineId", routine.routineId());
        context.put("trigger", trigger);
        context.put("idempotencyKey", key);
        if (routine.botId() != null) {
            context.put(EventPayloadKeys.BOT_ID, routine.botId());
        }
        if (!routine.input().isEmpty()) {
            context.put("routineInput", routine.input());
        }
        if (!routine.approvalPolicy().isEmpty()) {
            context.put("approvalPolicy", routine.approvalPolicy());
        }
        SubmitTaskCommand command = new SubmitTaskCommand(routine.userId(), routine.botId(), null, null,
                goal, TaskPriority.NORMAL, null, key, context);
        return taskService.get().submit(command)
                .map(AgentTask::taskId)
                .switchIfEmpty(Mono.error(new RuntimeExecutionException(
                        "task submission returned no task for routine " + routine.routineId())));
    }

    private Mono<Void> emitTriggered(RoutineDefinition routine, String trigger, String key, String taskId) {
        if (events.isEmpty()) {
            return Mono.empty();
        }
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put(EventPayloadKeys.ROUTINE_ID, routine.routineId());
        payload.put(EventPayloadKeys.TASK_ID, taskId);
        payload.put("trigger", trigger);
        payload.put("idempotencyKey", key);
        if (routine.skillId() != null) {
            payload.put(EventPayloadKeys.SKILL_ID, routine.skillId());
        }
        return events.get()
                .emit(routine.userId(), routine.botId(), taskId, null, null, null,
                        PlatformEventType.ROUTINE_TRIGGERED, payload)
                .onErrorResume(error -> {
                    log.warn("Unable to publish ROUTINE_TRIGGERED for {}: {}", routine.routineId(),
                            error.getMessage());
                    return Mono.<PlatformEvent>empty();
                })
                .then();
    }

    private Instant now() {
        return Instant.now(clock.orElse(Clock.systemUTC()));
    }
}