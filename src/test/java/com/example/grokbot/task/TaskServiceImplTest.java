package com.example.grokbot.task;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.example.grokbot.agent.domain.AgentTask;
import com.example.grokbot.common.enums.PlatformEventType;
import com.example.grokbot.common.enums.TaskStatus;
import com.example.grokbot.common.error.NotFoundException;
import com.example.grokbot.event.AgentEventTranslator;
import com.example.grokbot.infrastructure.persistence.InMemoryDocumentStore;
import com.example.grokbot.task.domain.SubmitTaskCommand;
import com.example.grokbot.task.domain.TaskQuery;
import com.example.grokbot.task.queue.InMemoryTaskQueue;
import com.example.grokbot.task.repository.AgentTaskRepositoryImpl;
import com.example.grokbot.task.support.RuntimeEventPublisher;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import reactor.test.StepVerifier;

/** Submission, idempotency, tenant scoping, cancellation, retry and child resolution. */
@Timeout(30)
class TaskServiceImplTest {

    private AgentTaskRepositoryImpl repository;
    private InMemoryTaskQueue queue;
    private TaskTestFixtures.FakeEventService events;
    private TaskTestFixtures.RecordingDispatcher dispatcher;
    private TaskServiceImpl service;

    @BeforeEach
    void setUp() {
        repository = new AgentTaskRepositoryImpl(new InMemoryDocumentStore());
        queue = new InMemoryTaskQueue();
        events = new TaskTestFixtures.FakeEventService();
        dispatcher = new TaskTestFixtures.RecordingDispatcher();
        RuntimeEventPublisher publisher = new RuntimeEventPublisher(events,
                (AgentEventTranslator) null);
        service = new TaskServiceImpl(repository, repository, repository, queue, publisher,
                TaskTestFixtures.properties(3, Duration.ZERO, Duration.ofSeconds(30), true, 4),
                TaskTestFixtures.CLOCK, dispatcher);
    }

    @Test
    void submitQueueEnabledPersistsQueuedAndEmitsLifecycleEvents() {
        AgentTask task = service.submit(command("key-1")).block();

        assertNotNull(task);
        assertEquals(TaskStatus.QUEUED, task.status());
        assertEquals(0, task.attempts());
        assertEquals(3, task.maxAttempts());
        assertEquals("deterministic", task.framework());
        assertEquals(1L, queue.size().block());
        assertEquals(List.of(PlatformEventType.TASK_CREATED, PlatformEventType.TASK_QUEUED),
                events.types());
        assertEquals("goal-1", events.last(PlatformEventType.TASK_CREATED)
                .payload().get("goal"));
    }

    @Test
    void submitIsIdempotentPerTenantAndKey() {
        AgentTask first = service.submit(command("same-key")).block();
        AgentTask second = service.submit(command("same-key")).block();

        assertNotNull(first);
        assertNotNull(second);
        assertEquals(first.taskId(), second.taskId());
        assertEquals(1L, repository.query(TaskQuery.byUser("user-a")).count().block());
        assertEquals(1L, queue.size().block());
    }

    @Test
    void submitWithoutQueueDispatchesImmediatelyAndPersistsCreated() {
        RuntimeEventPublisher publisher = new RuntimeEventPublisher(events,
                (AgentEventTranslator) null);
        TaskServiceImpl noQueue = new TaskServiceImpl(repository, repository, repository, queue,
                publisher, TaskTestFixtures.properties(3, Duration.ZERO, Duration.ofSeconds(30),
                        false, 4), TaskTestFixtures.CLOCK, dispatcher);

        AgentTask task = noQueue.submit(command(null)).block();

        assertNotNull(task);
        assertEquals(TaskStatus.CREATED, task.status());
        assertEquals(List.of(task.taskId()), dispatcher.dispatched());
        assertEquals(0L, queue.size().block());
        assertTrue(events.types().contains(PlatformEventType.TASK_CREATED));
        assertTrue(!events.types().contains(PlatformEventType.TASK_QUEUED));
    }

    @Test
    void getEnforcesTenantIsolation() {
        AgentTask task = service.submit(command("tenant-key")).block();

        StepVerifier.create(service.get("user-a", task.taskId()))
                .assertNext(found -> assertEquals(task.taskId(), found.taskId()))
                .verifyComplete();
        StepVerifier.create(service.get("user-b", task.taskId()))
                .expectError(NotFoundException.class)
                .verify();
        StepVerifier.create(service.get(task.taskId()))
                .assertNext(found -> assertEquals("user-a", found.userId()))
                .verifyComplete();
    }

    @Test
    void cancelMarksTerminalAndPropagatesToDispatcher() {
        AgentTask task = service.submit(command("cancel-key")).block();

        AgentTask cancelled = service.cancel(task.taskId()).block();

        assertNotNull(cancelled);
        assertEquals(TaskStatus.CANCELLED, cancelled.status());
        assertEquals(List.of(task.taskId()), dispatcher.cancelled());
        assertTrue(events.types().contains(PlatformEventType.TASK_CANCELLED));
        assertEquals(TaskStatus.CANCELLED, service.cancel(task.taskId()).block().status());
    }

    @Test
    void pauseAndResumeMoveTaskThroughPausedAndQueued() {
        AgentTask task = service.submit(command("pause-key")).block();
        assertNotNull(task);

        AgentTask paused = service.pause(task.taskId()).block();
        assertNotNull(paused);
        assertEquals(TaskStatus.PAUSED, paused.status());
        assertEquals(List.of(task.taskId()), dispatcher.paused());

        AgentTask resumed = service.resume(task.taskId()).block();
        assertNotNull(resumed);
        assertEquals(TaskStatus.QUEUED, resumed.status());
    }

    @Test
    void retryMovesFailedTaskBackToRetryingAndQueuesIt() {
        AgentTask task = service.submit(command("retry-key")).block();
        repository.markRunning(task.taskId(), "w1", TaskTestFixtures.NOW.plusSeconds(60),
                TaskTestFixtures.NOW).block();
        repository.markFailed(task.taskId(), "boom", TaskTestFixtures.NOW).block();
        events.clear();
        queue.dequeue().block();

        AgentTask retried = service.retry(task.taskId()).block();

        assertNotNull(retried);
        assertEquals(TaskStatus.RETRYING, retried.status());
        assertTrue(events.types().contains(PlatformEventType.TASK_RETRYING));
        assertEquals(1L, queue.size().block());
    }

    @Test
    void cancelRejectsNothingButRetryRejectsTerminalTasks() {
        AgentTask task = service.submit(command("terminal-key")).block();
        service.cancel(task.taskId()).block();

        assertThrows(com.example.grokbot.common.error.ConflictException.class,
                () -> service.retry(task.taskId()).block());
        assertEquals(TaskStatus.CANCELLED, service.cancel(task.taskId()).block().status());
    }

    @Test
    void childrenAndActiveChildrenAreScopedToParent() {
        AgentTask parent = service.submit(command("parent-key")).block();
        repository.markRunning(parent.taskId(), "w1", TaskTestFixtures.NOW.plusSeconds(60),
                TaskTestFixtures.NOW).block();
        repository.markWaitingChildren(parent.taskId(), TaskTestFixtures.NOW).block();
        service.submit(childCommand(parent.taskId(), "child-1")).block();
        service.submit(childCommand(parent.taskId(), "child-2")).block();

        List<AgentTask> children = service.children(parent.taskId()).block();
        assertNotNull(children);
        assertEquals(2, children.size());
        assertEquals(2, service.activeChildren(parent.taskId()).block());

        service.cancel(children.get(0).taskId()).block();
        assertEquals(1, service.activeChildren(parent.taskId()).block());
    }

    @Test
    void onChildCompletedResolvesWaitingParentToSucceeded() {
        AgentTask parent = TaskTestFixtures.task("parent-ok", "user-a", null,
                TaskStatus.WAITING_CHILDREN, 1, 3, "parent goal");
        repository.create(parent).block();
        createChild("child-ok-1", "parent-ok", TaskStatus.SUCCEEDED, "alpha");
        createChild("child-ok-2", "parent-ok", TaskStatus.SUCCEEDED, "beta");
        events.clear();

        service.onChildCompleted("parent-ok").block();

        AgentTask resolved = repository.findById("parent-ok").block();
        assertEquals(TaskStatus.SUCCEEDED, resolved.status());
        assertTrue(resolved.resultSummary().contains("alpha"));
        assertTrue(resolved.resultSummary().contains("beta"));
        assertTrue(events.types().contains(PlatformEventType.TASK_COMPLETED));
        assertEquals(resolved.resultSummary(),
                events.last(PlatformEventType.MEMORY_EXTRACT_REQUESTED)
                        .payload().get("resultSummary"));
    }

    @Test
    void onChildCompletedRequeuesParentWhenAChildFailed() {
        AgentTask parent = TaskTestFixtures.task("parent-fail", "user-a", null,
                TaskStatus.WAITING_CHILDREN, 1, 3, "parent goal");
        repository.create(parent).block();
        createChild("child-fail-1", "parent-fail", TaskStatus.SUCCEEDED, "alpha");
        createChild("child-fail-2", "parent-fail", TaskStatus.FAILED, null);
        events.clear();

        service.onChildCompleted("parent-fail").block();

        AgentTask resolved = repository.findById("parent-fail").block();
        assertEquals(TaskStatus.RETRYING, resolved.status());
        assertTrue(events.types().contains(PlatformEventType.TASK_RETRYING));
        assertEquals(1L, queue.size().block());
    }

    @Test
    void countByUserAndStatus() {
        service.submit(command("count-1")).block();
        service.submit(command("count-2")).block();

        assertEquals(2L, service.count("user-a", TaskStatus.QUEUED).block());
        assertEquals(0L, service.count("user-b", TaskStatus.QUEUED).block());
    }

    private void createChild(String childId, String parentId, TaskStatus status, String summary) {
        AgentTask child = new AgentTask(childId, parentId, "user-a", "bot-1", null, null, "child",
                status, com.example.grokbot.common.enums.TaskPriority.NORMAL, Map.of(), summary,
                null, 1, 3, null, null, null, "deterministic", TaskTestFixtures.NOW,
                TaskTestFixtures.NOW, null, TaskTestFixtures.NOW);
        repository.create(child).block();
    }

    private static SubmitTaskCommand command(String idempotencyKey) {
        return new SubmitTaskCommand("user-a", "bot-1", "conv-1", null, "goal-1", null, null,
                idempotencyKey, Map.of());
    }

    private static SubmitTaskCommand childCommand(String parentId, String key) {
        return new SubmitTaskCommand("user-a", "bot-1", "conv-1", parentId, "child goal", null,
                null, key, Map.of());
    }
}