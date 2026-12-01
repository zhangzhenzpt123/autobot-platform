package com.example.grokbot.task;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.example.grokbot.agent.domain.AgentRun;
import com.example.grokbot.agent.domain.RunCheckpoint;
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
import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import reactor.test.StepVerifier;

/** Lease recovery: stale RUNNING tasks become RETRYING and resume from the latest checkpoint. */
@Timeout(30)
class TaskRecoveryServiceTest {

    @Test
    void startupRecoveryRequeuesStaleRunningTaskAndFailsItsZombieRun() {
        RecoveryFixture fixture = fixture(3);
        fixture.tasks().create(TaskTestFixtures.task("task-stale", "user-a", TaskStatus.QUEUED)).block();
        fixture.tasks().markRunning("task-stale", "dead-worker",
                TaskTestFixtures.NOW.minusSeconds(30), TaskTestFixtures.NOW.minusSeconds(120)).block();
        AgentRun zombie = new AgentRun("run-zombie", "task-stale", null, "bot-1", "user-a",
                RunStatus.RUNNING, "deterministic", 1, null, null, Map.of(), Map.of(),
                TaskTestFixtures.NOW, null);
        fixture.runs().create(zombie).block();
        fixture.checkpoints().save(new RunCheckpoint("ckpt-1", "task-stale", "run-zombie", 2,
                List.of("fs.read:1", "shell.exec:2"), null, null,
                Map.of("lastTool", "shell.exec"), TaskTestFixtures.NOW, TaskTestFixtures.NOW)).block();

        StepVerifier.create(fixture.recovery().recoverOnStartup())
                .expectNext(1)
                .verifyComplete();

        assertEquals(TaskStatus.RETRYING, fixture.tasks().findById("task-stale").block().status());
        assertEquals(1L, fixture.queue().size().block());
        assertEquals(RunStatus.FAILED,
                fixture.runs().findById("run-zombie").block().status());
        assertTrue(fixture.events().types().contains(PlatformEventType.TASK_RETRYING));
        RunCheckpoint checkpoint = fixture.checkpoints().findLatestByTask("task-stale").block();
        assertNotNull(checkpoint);
        assertEquals(2, checkpoint.stepIndex());
        assertEquals(List.of("fs.read:1", "shell.exec:2"), checkpoint.completedSteps());
    }

    @Test
    void staleTaskIsFailedWhenAttemptsAreExhausted() {
        RecoveryFixture fixture = fixture(2);
        fixture.tasks().create(TaskTestFixtures.task("task-exhausted", "user-a", null,
                TaskStatus.QUEUED, 1, 2, "goal")).block();
        fixture.tasks().markRunning("task-exhausted", "dead-worker",
                TaskTestFixtures.NOW.minusSeconds(30), TaskTestFixtures.NOW.minusSeconds(120)).block();

        StepVerifier.create(fixture.recovery().recoverOnStartup())
                .expectNext(1)
                .verifyComplete();

        assertEquals(TaskStatus.FAILED, fixture.tasks().findById("task-exhausted").block().status());
        assertTrue(fixture.events().types().contains(PlatformEventType.TASK_FAILED));
        assertEquals(0L, fixture.queue().size().block());
    }

    @Test
    void orphanedQueuedTaskIsRequeued() {
        RecoveryFixture fixture = fixture(3);
        fixture.tasks().create(TaskTestFixtures.task("task-orphan", "user-a", TaskStatus.QUEUED)).block();

        StepVerifier.create(fixture.recovery().recoverOnce())
                .expectNext(1)
                .verifyComplete();

        assertEquals(1L, fixture.queue().size().block());
        assertEquals("task-orphan", fixture.queue().dequeue().block());
    }

    @Test
    void freshRunningTaskIsNotTouched() {
        RecoveryFixture fixture = fixture(3);
        fixture.tasks().create(TaskTestFixtures.task("task-fresh", "user-a", TaskStatus.QUEUED)).block();
        fixture.tasks().markRunning("task-fresh", "alive-worker",
                TaskTestFixtures.NOW.plusSeconds(120), TaskTestFixtures.NOW).block();

        StepVerifier.create(fixture.recovery().recoverOnce())
                .expectNext(0)
                .verifyComplete();

        assertEquals(TaskStatus.RUNNING, fixture.tasks().findById("task-fresh").block().status());
        assertEquals(0L, fixture.queue().size().block());
    }

    private static RecoveryFixture fixture(int maxAttempts) {
        InMemoryDocumentStore store = new InMemoryDocumentStore();
        AgentTaskRepositoryImpl tasks = new AgentTaskRepositoryImpl(store);
        AgentRunRepositoryImpl runs = new AgentRunRepositoryImpl(store);
        RunCheckpointRepositoryImpl checkpoints = new RunCheckpointRepositoryImpl(store,
                TaskTestFixtures.CLOCK);
        InMemoryTaskQueue queue = new InMemoryTaskQueue();
        TaskTestFixtures.FakeEventService events = new TaskTestFixtures.FakeEventService();
        RuntimeEventPublisher publisher = new RuntimeEventPublisher(events,
                (AgentEventTranslator) null);
        TaskTestFixtures.RecordingDispatcher dispatcher = new TaskTestFixtures.RecordingDispatcher();
        AutoBotProperties properties = TaskTestFixtures.properties(maxAttempts, Duration.ZERO,
                Duration.ofSeconds(10), true, 4);
        TaskRecoveryService recovery = new TaskRecoveryService(tasks, runs, checkpoints, queue,
                dispatcher, publisher, properties, TaskTestFixtures.CLOCK);
        return new RecoveryFixture(recovery, tasks, runs, checkpoints, queue, events);
    }

    private record RecoveryFixture(TaskRecoveryService recovery, AgentTaskRepositoryImpl tasks,
            AgentRunRepositoryImpl runs, RunCheckpointRepository checkpoints,
            InMemoryTaskQueue queue, TaskTestFixtures.FakeEventService events) {
    }
}