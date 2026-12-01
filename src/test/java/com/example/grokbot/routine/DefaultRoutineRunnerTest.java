package com.example.grokbot.routine;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.example.grokbot.agent.domain.AgentTask;
import com.example.grokbot.common.enums.TaskPriority;
import com.example.grokbot.common.enums.TaskStatus;
import com.example.grokbot.common.enums.TriggerType;
import com.example.grokbot.common.error.NotFoundException;
import com.example.grokbot.common.error.PolicyDeniedException;
import com.example.grokbot.common.error.RuntimeExecutionException;
import com.example.grokbot.infrastructure.config.AutoBotProperties;
import com.example.grokbot.infrastructure.persistence.InMemoryDocumentStore;
import com.example.grokbot.routine.domain.RoutineDefinition;
import com.example.grokbot.routine.domain.RoutineRun;
import com.example.grokbot.routine.repository.DocumentRoutineRepository;
import com.example.grokbot.routine.repository.DocumentRoutineRunRepository;
import com.example.grokbot.routine.trigger.CronTriggerEngine;
import com.example.grokbot.skill.SkillExecutor;
import com.example.grokbot.skill.domain.SkillDefinition;
import com.example.grokbot.task.TaskService;
import com.example.grokbot.task.domain.SubmitTaskCommand;
import com.example.grokbot.task.domain.TaskQuery;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;

class DefaultRoutineRunnerTest {

    private static final Instant NOW = Instant.parse("2026-01-01T00:00:00Z");
    private static final Clock CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);

    private DocumentRoutineRepository routineRepository;
    private DocumentRoutineRunRepository runRepository;
    private FakeTaskService taskService;
    private DefaultRoutineRunner runner;
    private AutoBotProperties properties;

    @BeforeEach
    void setUp() {
        InMemoryDocumentStore store = new InMemoryDocumentStore();
        routineRepository = new DocumentRoutineRepository(store);
        runRepository = new DocumentRoutineRunRepository(store);
        taskService = new FakeTaskService();
        properties = new AutoBotProperties();
        runner = new DefaultRoutineRunner(runRepository, runRepository, Optional.of(taskService),
                Optional.empty(), Optional.empty(), Optional.of(CLOCK));
    }

    @Test
    void runCreatesTaskPersistsRunAndPassesIdempotencyKey() {
        String taskId = runner.run(routine(), "CRON", "key-1").block();

        assertThat(taskId).isEqualTo("task_1");
        assertThat(taskService.commands).hasSize(1);
        SubmitTaskCommand command = taskService.commands.get(0);
        assertThat(command.userId()).isEqualTo("u1");
        assertThat(command.botId()).isEqualTo("b1");
        assertThat(command.idempotencyKey()).isEqualTo("key-1");
        assertThat(command.goal()).contains("Daily report");
        assertThat(command.context()).containsEntry("routineId", "rt_1");
        assertThat(command.context()).containsEntry("trigger", "CRON");

        RoutineRun run = runRepository.findByTaskId("task_1").block();
        assertThat(run).isNotNull();
        assertThat(run.routineRunId()).startsWith("rr_");
        assertThat(run.status()).isEqualTo("SUBMITTED");
        assertThat(run.idempotencyKey()).isEqualTo("key-1");
        assertThat(run.startedAt()).isEqualTo(NOW);
    }

    @Test
    void duplicateTriggerDoesNotCreateASecondTask() {
        String first = runner.run(routine(), "CRON", "key-1").block();
        String second = runner.run(routine(), "CRON", "key-1").block();

        assertThat(first).isEqualTo(second);
        assertThat(taskService.commands).hasSize(1);
    }

    @Test
    void differentOccurrenceCreatesAnotherTask() {
        runner.run(routine(), "CRON", "key-1").block();
        String second = runner.run(routine(), "CRON", "key-2").block();

        assertThat(second).isEqualTo("task_2");
        assertThat(taskService.commands).hasSize(2);
    }

    @Test
    void missingTaskServiceFailsClosedAndMarksRunFailed() {
        DefaultRoutineRunner withoutTasks = new DefaultRoutineRunner(runRepository, runRepository,
                Optional.empty(), Optional.empty(), Optional.empty(), Optional.of(CLOCK));

        StepVerifier.create(withoutTasks.run(routine(), "CRON", "key-x"))
                .expectError(RuntimeExecutionException.class)
                .verify();

        RoutineRun failed = runRepository.findByIdempotencyKey("key-x").block();
        assertThat(failed).isNotNull();
        assertThat(failed.status()).isEqualTo("FAILED");
    }

    @Test
    void webhookTokenVerificationAndIdempotentDispatch() {
        RoutineDefinition webhook = webhookRoutine("secret-token");
        routineRepository.save(webhook).block();
        WebhookTriggerService webhooks = new WebhookTriggerService(routineRepository, runner,
                properties, Optional.of(CLOCK));

        assertThat(webhooks.verify(webhook, "secret-token")).isTrue();
        assertThat(webhooks.verify(webhook, "wrong-token")).isFalse();
        assertThat(webhooks.verify(webhook, null)).isFalse();

        Map<String, Object> payload = Map.of("event", "push", "idempotencyKey", "delivery-1");
        String first = webhooks.trigger("rt_webhook", "secret-token", payload).block();
        String second = webhooks.trigger("rt_webhook", "secret-token", payload).block();

        assertThat(first).isEqualTo("task_1");
        assertThat(second).isEqualTo(first);
        assertThat(taskService.commands).hasSize(1);

        StepVerifier.create(webhooks.trigger("rt_webhook", "bad", payload))
                .expectError(PolicyDeniedException.class)
                .verify();
    }

    @Test
    void webhookIdempotencyKeyDefaultsToStablePayloadHash() {
        RoutineDefinition webhook = webhookRoutine("token");
        WebhookTriggerService webhooks = new WebhookTriggerService(routineRepository, runner,
                properties, Optional.of(CLOCK));

        String key1 = webhooks.idempotencyKey(webhook, Map.of("a", 1, "b", 2));
        String key2 = webhooks.idempotencyKey(webhook, Map.of("b", 2, "a", 1));

        assertThat(key1).isEqualTo(key2);
        assertThat(key1).startsWith("webhook:rt_webhook:");
    }

    @Test
    void routineServiceCreatesTriggersAndListsRuns() {
        RoutineScheduler scheduler = new PersistentRoutineScheduler(routineRepository,
                new CronTriggerEngine(), runner, Optional.empty(), properties, Optional.of(CLOCK));
        WebhookTriggerService webhooks = new WebhookTriggerService(routineRepository, runner,
                properties, Optional.of(CLOCK));
        DefaultRoutineService service = new DefaultRoutineService(routineRepository, runRepository,
                scheduler, new CronTriggerEngine(), runner, webhooks, Optional.of(CLOCK));

        RoutineDefinition created = service.create("u1", new RoutineService.CreateRoutineCommand(
                "Hourly check", "b1", "skill-1", TriggerType.INTERVAL, "PT1H", "UTC",
                Map.of("k", "v"), true, Map.of())).block();

        assertThat(created).isNotNull();
        assertThat(created.routineId()).startsWith("rt_");
        assertThat(created.nextTriggerAt()).isEqualTo(NOW.plusSeconds(3600));
        assertThat(service.list("u1", 10, 0).block()).hasSize(1);

        RoutineRun manual = service.trigger("u1", created.routineId()).block();
        assertThat(manual).isNotNull();
        assertThat(manual.taskId()).isEqualTo("task_1");

        RoutineDefinition paused = service.pause("u1", created.routineId()).block();
        assertThat(paused.enabled()).isFalse();
        RoutineDefinition resumed = service.resume("u1", created.routineId()).block();
        assertThat(resumed.enabled()).isTrue();

        assertThatThrownBy(() -> service.get("u2", created.routineId()).block())
                .isInstanceOf(NotFoundException.class);
        assertThat(service.runs("u1", created.routineId(), 10).block()).isNotEmpty();

        service.delete("u1", created.routineId()).block();
        assertThat(routineRepository.findById(created.routineId()).block()).isNull();
    }

    @Test
    void routineServiceWebhookTriggerReturnsPersistedRun() {
        RoutineDefinition webhook = webhookRoutine("hook-token");
        routineRepository.save(webhook).block();
        RoutineScheduler scheduler = new PersistentRoutineScheduler(routineRepository,
                new CronTriggerEngine(), runner, Optional.empty(), properties, Optional.of(CLOCK));
        WebhookTriggerService webhooks = new WebhookTriggerService(routineRepository, runner,
                properties, Optional.of(CLOCK));
        DefaultRoutineService service = new DefaultRoutineService(routineRepository, runRepository,
                scheduler, new CronTriggerEngine(), runner, webhooks, Optional.of(CLOCK));

        RoutineRun run = service.triggerWebhook("rt_webhook", "hook-token",
                Map.of("idempotencyKey", "delivery-9")).block();

        assertThat(run).isNotNull();
        assertThat(run.taskId()).isEqualTo("task_1");
        assertThat(run.trigger()).isEqualTo("WEBHOOK");
    }

    private static RoutineDefinition routine() {
        return new RoutineDefinition("rt_1", "u1", "b1", "Daily report", "skill-1", TriggerType.CRON,
                "*/5 * * * * *", "UTC", Map.of("range", "day"), true, Map.of(), null, null, null, NOW,
                NOW);
    }

    private static RoutineDefinition webhookRoutine(String token) {
        return new RoutineDefinition("rt_webhook", "u1", "b1", "Webhook routine", "skill-1",
                TriggerType.WEBHOOK, token, "UTC", Map.of(), true, Map.of(), null, null, null, NOW,
                NOW);
    }

    private static final class FakeTaskService implements TaskService {

        private final List<SubmitTaskCommand> commands = new ArrayList<>();
        private int counter;

        @Override
        public Mono<AgentTask> submit(SubmitTaskCommand command) {
            commands.add(command);
            counter++;
            String taskId = "task_" + counter;
            return Mono.just(new AgentTask(taskId, null, command.userId(), command.botId(), null, null,
                    command.goal(), TaskStatus.QUEUED, command.priority(), command.context(), null,
                    null, 0, 3, null, null, command.idempotencyKey(), null, Instant.now(),
                    Instant.now(), null, null));
        }

        @Override
        public Mono<AgentTask> get(String taskId) {
            return Mono.empty();
        }

        @Override
        public Mono<AgentTask> get(String userId, String taskId) {
            return Mono.empty();
        }

        @Override
        public Mono<List<AgentTask>> list(TaskQuery query) {
            return Mono.just(List.of());
        }

        @Override
        public Mono<AgentTask> cancel(String taskId) {
            return Mono.empty();
        }

        @Override
        public Mono<AgentTask> pause(String taskId) {
            return Mono.empty();
        }

        @Override
        public Mono<AgentTask> resume(String taskId) {
            return Mono.empty();
        }

        @Override
        public Mono<AgentTask> retry(String taskId) {
            return Mono.empty();
        }

        @Override
        public Mono<List<AgentTask>> children(String taskId) {
            return Mono.just(List.of());
        }

        @Override
        public Mono<Integer> activeChildren(String parentTaskId) {
            return Mono.just(0);
        }

        @Override
        public Mono<Void> onChildCompleted(String parentTaskId) {
            return Mono.empty();
        }

        @Override
        public Mono<Long> count(String userId, TaskStatus status) {
            return Mono.just(0L);
        }
    }
    @Test
    void skillExecutorRendersTheGoal() {
        FakeSkillExecutor skills = new FakeSkillExecutor();
        DefaultRoutineRunner withSkills = new DefaultRoutineRunner(runRepository, runRepository,
                Optional.of(taskService), Optional.of(skills), Optional.empty(), Optional.of(CLOCK));

        withSkills.run(routine(), "CRON", "key-skill").block();

        assertThat(taskService.commands).hasSize(1);
        assertThat(taskService.commands.get(0).goal()).isEqualTo("rendered skill goal");
    }

    @Test
    void webhookHmacTokenUsesConfiguredSecret() {
        properties.getRoutine().setWebhookSecret("cfg-secret");
        RoutineDefinition webhook = new RoutineDefinition("rt_hmac", "u1", "b1", "Hmac", "skill-1",
                TriggerType.WEBHOOK, "", "UTC", Map.of(), true, Map.of(), null, null, null, NOW, NOW);
        WebhookTriggerService webhooks = new WebhookTriggerService(routineRepository, runner,
                properties, Optional.of(CLOCK));

        String token = webhooks.issueToken(webhook);

        assertThat(token).startsWith("rt_hmac.");
        assertThat(webhooks.verify(webhook, token)).isTrue();
        assertThat(webhooks.verify(webhook, "rt_hmac.deadbeef")).isFalse();
    }

    @Test
    void routineServiceUpdateRecomputesNextFireTime() {
        RoutineScheduler scheduler = new PersistentRoutineScheduler(routineRepository,
                new CronTriggerEngine(), runner, Optional.empty(), properties, Optional.of(CLOCK));
        WebhookTriggerService webhooks = new WebhookTriggerService(routineRepository, runner,
                properties, Optional.of(CLOCK));
        DefaultRoutineService service = new DefaultRoutineService(routineRepository, runRepository,
                scheduler, new CronTriggerEngine(), runner, webhooks, Optional.of(CLOCK));
        RoutineDefinition created = service.create("u1", new RoutineService.CreateRoutineCommand(
                "Hourly", "b1", "skill-1", TriggerType.INTERVAL, "PT1H", "UTC", Map.of(), true,
                Map.of())).block();

        RoutineDefinition patch = new RoutineDefinition(null, null, null, "Every two hours", null,
                TriggerType.INTERVAL, "PT2H", null, Map.of(), created.enabled(), Map.of(), null, null,
                null, null, null);
        RoutineDefinition updated = service.update("u1", created.routineId(), patch).block();

        assertThat(updated).isNotNull();
        assertThat(updated.name()).isEqualTo("Every two hours");
        assertThat(updated.nextTriggerAt()).isEqualTo(NOW.plusSeconds(7200));

        RoutineDefinition invalid = new RoutineDefinition(null, null, null, null, null,
                TriggerType.CRON, "not valid", null, Map.of(), created.enabled(), Map.of(), null,
                null, null, null, null);
        org.assertj.core.api.Assertions.assertThatThrownBy(
                () -> service.update("u1", created.routineId(), invalid).block())
                .isInstanceOf(com.example.grokbot.common.error.InvalidRequestException.class);
    }

    private static final class FakeSkillExecutor implements SkillExecutor {

        @Override
        public Mono<SkillExecutionResult> execute(SkillExecutionCommand command) {
            return Mono.just(new SkillExecutionResult((SkillDefinition) null, "rendered skill goal",
                    "instructions", command.input()));
        }
    }
}
