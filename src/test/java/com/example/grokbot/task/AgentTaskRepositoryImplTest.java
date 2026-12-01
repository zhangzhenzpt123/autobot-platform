package com.example.grokbot.task;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.example.grokbot.agent.domain.AgentTask;
import com.example.grokbot.common.enums.TaskPriority;
import com.example.grokbot.common.enums.TaskStatus;
import com.example.grokbot.infrastructure.persistence.InMemoryDocumentStore;
import com.example.grokbot.task.domain.TaskQuery;
import com.example.grokbot.task.repository.AgentTaskRepositoryImpl;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import reactor.core.publisher.Flux;
import reactor.core.scheduler.Schedulers;
import reactor.test.StepVerifier;

/** CAS semantics, tenant isolation and listing behaviour of the task repository adapter. */
@Timeout(30)
class AgentTaskRepositoryImplTest {

    private AgentTaskRepositoryImpl repository;

    @BeforeEach
    void setUp() {
        repository = new AgentTaskRepositoryImpl(new InMemoryDocumentStore());
    }

    @Test
    void createAndTenantScopedReads() {
        repository.create(TaskTestFixtures.task("task-1", "user-a", TaskStatus.QUEUED)).block();

        StepVerifier.create(repository.findById("task-1"))
                .assertNext(task -> assertEquals("user-a", task.userId()))
                .verifyComplete();
        StepVerifier.create(repository.findById("user-a", "task-1"))
                .assertNext(task -> assertEquals(TaskStatus.QUEUED, task.status()))
                .verifyComplete();
        StepVerifier.create(repository.findById("user-b", "task-1")).verifyComplete();
    }

    @Test
    void markRunningIsAnAtomicCasWithExactlyOneWinner() {
        repository.create(TaskTestFixtures.task("task-cas", "user-a", TaskStatus.QUEUED)).block();
        Instant now = TaskTestFixtures.NOW;

        Long winners = Flux.range(0, 32)
                .flatMap(index -> repository
                        .markRunning("task-cas", "worker-" + index, now.plusSeconds(60), now)
                        .subscribeOn(Schedulers.parallel()))
                .filter(Boolean::booleanValue)
                .count()
                .block();

        assertEquals(1L, winners);
        AgentTask claimed = repository.findById("task-cas").block();
        assertNotNull(claimed);
        assertEquals(TaskStatus.RUNNING, claimed.status());
        assertEquals(1, claimed.attempts());
        assertNotNull(claimed.leaseOwner());
        assertNotNull(claimed.startedAt());

        assertFalse(repository.markRunning("task-cas", "worker-late", now.plusSeconds(60), now).block());
    }

    @Test
    void retryingTaskCanBeClaimedAgainAndAttemptsGrow() {
        repository.create(TaskTestFixtures.task("task-retry", "user-a", TaskStatus.QUEUED)).block();
        Instant now = TaskTestFixtures.NOW;
        assertTrue(repository.markRunning("task-retry", "w1", now.plusSeconds(60), now).block());
        assertTrue(repository.prepareRetry("task-retry", "boom", now).block());

        AgentTask retrying = repository.findById("task-retry").block();
        assertEquals(TaskStatus.RETRYING, retrying.status());
        assertEquals(1, retrying.attempts());

        assertTrue(repository.markRunning("task-retry", "w1", now.plusSeconds(60), now).block());
        assertEquals(2, repository.findById("task-retry").block().attempts());
    }

    @Test
    void illegalTransitionsAreRejectedByMarkStatus() {
        repository.create(TaskTestFixtures.task("task-illegal", "user-a", TaskStatus.QUEUED)).block();
        Instant now = TaskTestFixtures.NOW;
        assertFalse(repository.markStatus("task-illegal", TaskStatus.QUEUED,
                TaskStatus.SUCCEEDED, now).block());
        assertFalse(repository.markStatus("task-illegal", TaskStatus.CREATED,
                TaskStatus.QUEUED, now).block());
        assertTrue(repository.markStatus("task-illegal", TaskStatus.QUEUED,
                TaskStatus.RUNNING, now).block());
    }

    @Test
    void tenantFilteredQueriesAndPaging() {
        repository.create(TaskTestFixtures.task("task-a1", "user-a", TaskStatus.QUEUED)).block();
        repository.create(TaskTestFixtures.task("task-a2", "user-a", TaskStatus.SUCCEEDED)).block();
        repository.create(TaskTestFixtures.task("task-b1", "user-b", TaskStatus.QUEUED)).block();

        StepVerifier.create(repository.findByUser("user-a", null, 10, 0))
                .expectNextCount(2)
                .verifyComplete();
        StepVerifier.create(repository.findByUser("user-a", TaskStatus.SUCCEEDED, 10, 0))
                .assertNext(task -> assertEquals("task-a2", task.taskId()))
                .verifyComplete();
        StepVerifier.create(repository.findByBot("user-a", "bot-1", 10, 0))
                .expectNextCount(2)
                .verifyComplete();

        List<AgentTask> filtered = repository.query(
                new TaskQuery("user-b", null, null, TaskStatus.QUEUED, 10, 0)).collectList().block();
        assertNotNull(filtered);
        assertEquals(List.of("task-b1"), filtered.stream().map(AgentTask::taskId).toList());
    }

    @Test
    void queuedTasksAreOrderedByPriorityThenCreation() {
        Instant older = TaskTestFixtures.NOW.minusSeconds(60);
        AgentTask low = new AgentTask("task-low", null, "user-a", "bot-1", null, null, "low",
                TaskStatus.QUEUED, TaskPriority.LOW, java.util.Map.of(), null, null, 0, 3, null,
                null, null, "deterministic", older, older, null, null);
        AgentTask urgent = new AgentTask("task-urgent", null, "user-a", "bot-1", null, null, "urgent",
                TaskStatus.QUEUED, TaskPriority.URGENT, java.util.Map.of(), null, null, 0, 3, null,
                null, null, "deterministic", TaskTestFixtures.NOW, TaskTestFixtures.NOW, null, null);
        AgentTask normal = new AgentTask("task-normal", null, "user-a", "bot-1", null, null, "normal",
                TaskStatus.QUEUED, TaskPriority.NORMAL, java.util.Map.of(), null, null, 0, 3, null,
                null, null, "deterministic", TaskTestFixtures.NOW, TaskTestFixtures.NOW, null, null);
        repository.create(low).block();
        repository.create(urgent).block();
        repository.create(normal).block();

        List<String> order = repository.findQueued(10)
                .map(AgentTask::taskId).collectList().block();
        assertNotNull(order);
        assertEquals(List.of("task-urgent", "task-normal", "task-low"), order);
    }

    @Test
    void leaseExpiryDrivesStaleRunningDetection() {
        repository.create(TaskTestFixtures.task("task-lease", "user-a", TaskStatus.QUEUED)).block();
        Instant now = TaskTestFixtures.NOW;
        assertTrue(repository.markRunning("task-lease", "w1", now.minusSeconds(1), now).block());

        StepVerifier.create(repository.findStaleRunning(now, 10))
                .assertNext(task -> assertEquals("task-lease", task.taskId()))
                .verifyComplete();
        assertTrue(repository.renewLease("task-lease", "w1", now.plusSeconds(120), now).block());
        StepVerifier.create(repository.findStaleRunning(now, 10)).verifyComplete();
        assertFalse(repository.renewLease("task-lease", "other-worker", now.plusSeconds(120), now).block());
    }

    @Test
    void idempotencyLookupIsTenantScoped() {
        AgentTask withKey = new AgentTask("task-idem", null, "user-a", "bot-1", null, null, "goal",
                TaskStatus.QUEUED, TaskPriority.NORMAL, java.util.Map.of(), null, null, 0, 3, null,
                null, "idem-key", "deterministic", TaskTestFixtures.NOW, TaskTestFixtures.NOW,
                null, null);
        repository.create(withKey).block();

        StepVerifier.create(repository.findByIdempotencyKey("user-a", "idem-key"))
                .assertNext(found -> assertTrue(found.isPresent()))
                .verifyComplete();
        StepVerifier.create(repository.findByIdempotencyKey("user-b", "idem-key"))
                .assertNext(found -> assertFalse(found.isPresent()))
                .verifyComplete();
    }

    @Test
    void markSucceededOnlyFromExecutionStatuses() {
        repository.create(TaskTestFixtures.task("task-succ", "user-a", TaskStatus.QUEUED)).block();
        Instant now = TaskTestFixtures.NOW;
        assertFalse(repository.markSucceeded("task-succ", "nope", now).block());
        assertTrue(repository.markRunning("task-succ", "w1", now.plusSeconds(60), now).block());
        assertTrue(repository.markSucceeded("task-succ", "done", now).block());

        AgentTask succeeded = repository.findById("task-succ").block();
        assertEquals(TaskStatus.SUCCEEDED, succeeded.status());
        assertEquals("done", succeeded.resultSummary());
        assertNotNull(succeeded.finishedAt());
        assertFalse(repository.cancel("task-succ", now).block());
    }

    @Test
    void countChildrenByStatusUsesParentAndTenantAwareFilter() {
        repository.create(TaskTestFixtures.task("parent", "user-a", TaskStatus.RUNNING)).block();
        repository.create(TaskTestFixtures.task("child-1", "user-a", "parent",
                TaskStatus.QUEUED, 0, 3, "child")).block();
        repository.create(TaskTestFixtures.task("child-2", "user-a", "parent",
                TaskStatus.SUCCEEDED, 0, 3, "child")).block();

        StepVerifier.create(repository.findByParent("parent")).expectNextCount(2).verifyComplete();
        assertEquals(1L, repository.countByParentAndStatusIn("parent",
                List.of(TaskStatus.QUEUED, TaskStatus.RUNNING)).block());
    }
}