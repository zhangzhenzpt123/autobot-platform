package com.example.grokbot.task;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.example.grokbot.agent.domain.AgentExecutionContext;
import com.example.grokbot.agent.domain.AgentRun;
import com.example.grokbot.agent.domain.AgentRuntimeEvent;
import com.example.grokbot.agent.domain.AgentTask;
import com.example.grokbot.agent.factory.AgentFactory;
import com.example.grokbot.agent.repository.RunCheckpointRepository;
import com.example.grokbot.common.enums.PlatformEventType;
import com.example.grokbot.common.enums.RunStatus;
import com.example.grokbot.common.enums.TaskStatus;
import com.example.grokbot.event.AgentEventTranslator;
import com.example.grokbot.infrastructure.config.AutoBotProperties;
import com.example.grokbot.infrastructure.persistence.InMemoryDocumentStore;
import com.example.grokbot.task.queue.InMemoryTaskQueue;
import com.example.grokbot.task.repository.AgentRunRepositoryImpl;
import com.example.grokbot.task.repository.AgentTaskRepositoryImpl;
import com.example.grokbot.task.repository.RunCheckpointRepositoryImpl;
import com.example.grokbot.task.support.RuntimeEventPublisher;
import com.example.grokbot.usage.TokenUsage;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import reactor.core.Disposable;
import reactor.core.publisher.Flux;
import reactor.test.StepVerifier;

/** Dispatcher lifecycle: CAS claim, run creation, checkpoints, retry/backoff, timeout and cancel. */
@Timeout(30)
class TaskDispatchServiceImplTest {

    @Test
    void dispatchSucceedsAndPersistsRunCheckpointAndEvents() {
        Fixture fixture = fixture(context -> Flux.just(
                new AgentRuntimeEvent.Thinking("planning"),
                new AgentRuntimeEvent.ToolStarted("shell.exec", "call-1", Map.of("cmd", "ls")),
                new AgentRuntimeEvent.ToolCompleted("shell.exec", "call-1", "file.txt", 12L),
                new AgentRuntimeEvent.Completed("hello world")),
                TaskTestFixtures.properties(3, Duration.ZERO, Duration.ofSeconds(10), true, 4));
        AgentTask task = TaskTestFixtures.task("task-ok", "user-a", TaskStatus.QUEUED);
        fixture.tasks().create(task).block();

        StepVerifier.create(fixture.dispatcher().dispatch("task-ok")).verifyComplete();

        AgentTask completed = fixture.tasks().findById("task-ok").block();
        assertNotNull(completed);
        assertEquals(TaskStatus.SUCCEEDED, completed.status());
        assertEquals(1, completed.attempts());
        assertEquals("hello world", completed.resultSummary());

        List<AgentRun> runs = fixture.runs().findByTask("task-ok").collectList().block();
        assertNotNull(runs);
        assertEquals(1, runs.size());
        assertEquals(RunStatus.COMPLETED, runs.get(0).status());
        assertEquals("hello world", runs.get(0).output());

        var checkpoint = fixture.checkpoints().findLatestByTask("task-ok").block();
        assertNotNull(checkpoint);
        assertEquals(1, checkpoint.stepIndex());
        assertEquals(List.of("shell.exec:call-1"), checkpoint.completedSteps());

        List<PlatformEventType> types = fixture.events().types();
        assertTrue(types.contains(PlatformEventType.TASK_DISPATCHED));
        assertTrue(types.contains(PlatformEventType.TASK_STATUS_CHANGED));
        assertTrue(types.contains(PlatformEventType.TASK_STARTED));
        assertTrue(types.contains(PlatformEventType.RUN_STARTED));
        assertTrue(types.contains(PlatformEventType.TOOL_STARTED));
        assertTrue(types.contains(PlatformEventType.TOOL_COMPLETED));
        assertTrue(types.contains(PlatformEventType.RUN_COMPLETED));
        assertTrue(types.contains(PlatformEventType.TASK_COMPLETED));
        assertTrue(types.contains(PlatformEventType.MEMORY_EXTRACT_REQUESTED));

        Map<String, Object> memoryPayload = fixture.events()
                .last(PlatformEventType.MEMORY_EXTRACT_REQUESTED).payload();
        assertEquals("user-a", memoryPayload.get("userId"));
        assertEquals("bot-1", memoryPayload.get("botId"));
        assertEquals("task-ok", memoryPayload.get("taskId"));
        assertEquals("goal-1", memoryPayload.get("goal"));
        assertEquals("hello world", memoryPayload.get("result"));
        assertEquals("hello world", memoryPayload.get("resultSummary"));
    }

    @Test
    void recordsTokenUsageOnTheRunAndTheEventStream() {
        Fixture fixture = fixture(context -> Flux.just(
                new AgentRuntimeEvent.UsageReported(TokenUsage.fromMap(
                        Map.of("prompt_tokens", 100, "completion_tokens", 40, "cached_tokens", 60),
                        "deepseek", "deepseek-chat", "agent:test", "user-a", "bot-1", null,
                        null, null)),
                new AgentRuntimeEvent.Completed("done")),
                TaskTestFixtures.properties(3, Duration.ZERO, Duration.ofSeconds(10), false, 4));
        fixture.tasks().create(TaskTestFixtures.task("task-usage", "user-a", TaskStatus.QUEUED))
                .block();

        StepVerifier.create(fixture.dispatcher().dispatch("task-usage")).verifyComplete();

        assertTrue(fixture.events().types().contains(PlatformEventType.TOKEN_USAGE));
        Map<String, Object> payload = fixture.events()
                .last(PlatformEventType.TOKEN_USAGE).payload();
        assertEquals(100L, payload.get("promptTokens"));
        assertEquals(40L, payload.get("completionTokens"));
        assertEquals(140L, payload.get("totalTokens"));
        assertEquals(60L, payload.get("cachedTokens"));
        assertEquals(60.0, payload.get("cacheHitPercent"));

        List<AgentRun> runs = fixture.runs().findByTask("task-usage").collectList().block();
        assertNotNull(runs);
        assertEquals(1, runs.size());
        Map<String, Object> usage = runs.get(0).usage();
        assertEquals(140L, usage.get("totalTokens"));
        assertEquals(60L, usage.get("cachedTokens"));
        assertEquals(1, usage.get("modelCalls"));
        assertTrue(usage.get("tokens") instanceof Map);
    }

    @Test
    void dispatchRetriesWithBackoffThenSucceeds() {
        AtomicInteger calls = new AtomicInteger();
        Fixture fixture = fixture(context -> {
            if (calls.getAndIncrement() == 0) {
                return Flux.just(new AgentRuntimeEvent.Failed("transient boom"));
            }
            return Flux.just(new AgentRuntimeEvent.Completed("recovered"));
        }, TaskTestFixtures.properties(3, Duration.ofMillis(1), Duration.ofSeconds(10), false, 4));
        fixture.tasks().create(TaskTestFixtures.task("task-retry", "user-a", TaskStatus.QUEUED)).block();

        StepVerifier.create(fixture.dispatcher().dispatch("task-retry")).verifyComplete();

        AgentTask task = fixture.tasks().findById("task-retry").block();
        assertEquals(TaskStatus.SUCCEEDED, task.status());
        assertEquals(2, task.attempts());
        List<AgentRun> runs = fixture.runs().findByTask("task-retry").collectList().block();
        assertEquals(2, runs.size());
        assertEquals(1, runs.stream().filter(run -> run.status() == RunStatus.FAILED).count());
        assertEquals(1, runs.stream().filter(run -> run.status() == RunStatus.COMPLETED).count());

        List<PlatformEventType> types = fixture.events().types();
        assertTrue(types.contains(PlatformEventType.TASK_RETRYING));
        Map<String, Object> retryPayload = fixture.events()
                .last(PlatformEventType.TASK_RETRYING).payload();
        assertEquals("transient boom", retryPayload.get("error"));
        assertEquals(2, retryPayload.get("attempt"));
        assertTrue(types.contains(PlatformEventType.TASK_COMPLETED));
    }

    @Test
    void dispatchFailsAfterMaxAttempts() {
        Fixture fixture = fixture(context -> Flux.just(new AgentRuntimeEvent.Failed("fatal")),
                TaskTestFixtures.properties(2, Duration.ofMillis(1), Duration.ofSeconds(10), false, 4));
        fixture.tasks().create(TaskTestFixtures.task("task-fatal", "user-a", null,
                TaskStatus.QUEUED, 0, 2, "goal-1")).block();

        StepVerifier.create(fixture.dispatcher().dispatch("task-fatal")).verifyComplete();

        AgentTask task = fixture.tasks().findById("task-fatal").block();
        assertEquals(TaskStatus.FAILED, task.status());
        assertEquals(2, task.attempts());
        assertTrue(task.error().contains("fatal"));
        assertEquals(2, fixture.runs().findByTask("task-fatal").count().block());
        Map<String, Object> failedPayload = fixture.events()
                .last(PlatformEventType.TASK_FAILED).payload();
        assertEquals("fatal", failedPayload.get("error"));
        assertEquals("goal-1", failedPayload.get("goal"));
        assertEquals("bot-1", failedPayload.get("botId"));
    }

    @Test
    void dispatchTimesOutAndFails() {
        Fixture fixture = fixture(context -> Flux.never(),
                TaskTestFixtures.properties(1, Duration.ZERO, Duration.ofMillis(60), false, 4));
        fixture.tasks().create(TaskTestFixtures.task("task-timeout", "user-a", null,
                TaskStatus.QUEUED, 0, 1, "goal-1")).block();

        StepVerifier.create(fixture.dispatcher().dispatch("task-timeout")).verifyComplete();

        AgentTask task = fixture.tasks().findById("task-timeout").block();
        assertEquals(TaskStatus.FAILED, task.status());
        assertNotNull(task.error());
        assertTrue(task.error().toLowerCase().contains("timeout")
                || task.error().contains("60"), task.error());
    }

    @Test
    void dispatchClaimsOnlyOnceForConcurrentWorkers() {
        Fixture fixture = fixture(context -> Flux.just(new AgentRuntimeEvent.Completed("once")),
                TaskTestFixtures.properties(3, Duration.ZERO, Duration.ofSeconds(10), true, 4));
        fixture.tasks().create(TaskTestFixtures.task("task-cas", "user-a", TaskStatus.QUEUED)).block();

        reactor.core.publisher.Mono<Void> first = fixture.dispatcher().dispatch("task-cas")
                .subscribeOn(reactor.core.scheduler.Schedulers.parallel());
        reactor.core.publisher.Mono<Void> second = fixture.dispatcher().dispatch("task-cas")
                .subscribeOn(reactor.core.scheduler.Schedulers.parallel());
        StepVerifier.create(Flux.merge(first, second)).verifyComplete();

        assertEquals(1L, fixture.runs().findByTask("task-cas").count().block());
        assertEquals(1, fixture.tasks().findById("task-cas").block().attempts());
    }

    @Test
    void cancelPropagatesToRuntimeAndMarksTaskCancelled() {
        Fixture fixture = fixture(context -> Flux.never(),
                TaskTestFixtures.properties(1, Duration.ZERO, Duration.ofSeconds(60), true, 4));
        fixture.tasks().create(TaskTestFixtures.task("task-cancel", "user-a", TaskStatus.QUEUED)).block();

        Disposable running = fixture.dispatcher().dispatch("task-cancel").subscribe();
        TaskTestFixtures.await(() -> fixture.activeRuns().size() == 1, 2000);
        AgentTask runningTask = fixture.tasks().findById("task-cancel").block();
        assertEquals(TaskStatus.RUNNING, runningTask.status());

        StepVerifier.create(fixture.dispatcher().cancel("task-cancel")).verifyComplete();

        assertEquals(TaskStatus.CANCELLED, fixture.tasks().findById("task-cancel").block().status());
        assertEquals(1, fixture.runtime().cancelledRuns().size());
        TaskTestFixtures.await(() -> fixture.activeRuns().size() == 0, 2000);
        assertEquals(RunStatus.CANCELLED,
                fixture.runs().findByTask("task-cancel").blockFirst().status());
        assertTrue(fixture.events().types().contains(PlatformEventType.TASK_CANCELLED));
        running.dispose();
    }

    @Test
    void dispatcherRejectsRetryOfTerminalTask() {
        Fixture fixture = fixture(context -> Flux.just(new AgentRuntimeEvent.Completed("done")),
                TaskTestFixtures.properties(2, Duration.ZERO, Duration.ofSeconds(10), true, 4));
        fixture.tasks().create(TaskTestFixtures.task("task-terminal", "user-a",
                TaskStatus.SUCCEEDED)).block();

        StepVerifier.create(fixture.dispatcher().retry("task-terminal"))
                .expectError(com.example.grokbot.common.error.ConflictException.class)
                .verify();
    }

    private static Fixture fixture(
            Function<AgentExecutionContext, Flux<AgentRuntimeEvent>> behavior,
            AutoBotProperties properties) {
        InMemoryDocumentStore store = new InMemoryDocumentStore();
        AgentTaskRepositoryImpl tasks = new AgentTaskRepositoryImpl(store);
        AgentRunRepositoryImpl runs = new AgentRunRepositoryImpl(store);
        RunCheckpointRepository checkpoints = new RunCheckpointRepositoryImpl(store,
                TaskTestFixtures.CLOCK);
        TaskTestFixtures.FakeEventService events = new TaskTestFixtures.FakeEventService();
        RuntimeEventPublisher publisher = new RuntimeEventPublisher(events,
                (AgentEventTranslator) null);
        TaskTestFixtures.FakeAgentRuntime runtime = new TaskTestFixtures.FakeAgentRuntime(
                "deterministic", behavior);
        InMemoryTaskQueue queue = new InMemoryTaskQueue();
        ActiveRunRegistry activeRuns = new ActiveRunRegistry();
        DefaultTaskExecutionContextFactory contextFactory = new DefaultTaskExecutionContextFactory(
                checkpoints, (AgentFactory) null);
        TaskDispatchServiceImpl dispatcher = new TaskDispatchServiceImpl(tasks, runs, checkpoints,
                new TaskTestFixtures.FakeRegistry(runtime), contextFactory, publisher, activeRuns,
                queue, new WorkerIdentity("worker-test"), properties, TaskTestFixtures.CLOCK, null);
        return new Fixture(dispatcher, tasks, runs, checkpoints, queue, events, runtime, activeRuns);
    }

    private record Fixture(TaskDispatchServiceImpl dispatcher, AgentTaskRepositoryImpl tasks,
            AgentRunRepositoryImpl runs, RunCheckpointRepository checkpoints,
            InMemoryTaskQueue queue, TaskTestFixtures.FakeEventService events,
            TaskTestFixtures.FakeAgentRuntime runtime, ActiveRunRegistry activeRuns) {
    }
}