package com.example.grokbot.task;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.example.grokbot.agent.domain.AgentRun;
import com.example.grokbot.agent.repository.AgentRunRepository;
import com.example.grokbot.common.enums.RunStatus;
import com.example.grokbot.common.enums.TaskStatus;
import com.example.grokbot.infrastructure.persistence.InMemoryDocumentStore;
import com.example.grokbot.task.repository.AgentRunRepositoryImpl;
import com.example.grokbot.task.repository.AgentTaskRepositoryImpl;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import reactor.test.StepVerifier;

/** Heartbeat renews live leases and aborts runs whose lease was lost. */
@Timeout(30)
class TaskLeaseHeartbeatTest {

    @Test
    void heartbeatRenewsLeaseForActiveRun() {
        InMemoryDocumentStore store = new InMemoryDocumentStore();
        AgentTaskRepositoryImpl tasks = new AgentTaskRepositoryImpl(store);
        AgentRunRepository runs = new AgentRunRepositoryImpl(store);
        ActiveRunRegistry activeRuns = new ActiveRunRegistry();
        tasks.create(TaskTestFixtures.task("task-live", "user-a", TaskStatus.QUEUED)).block();
        tasks.markRunning("task-live", "worker-test", TaskTestFixtures.NOW.plusSeconds(60),
                TaskTestFixtures.NOW).block();
        activeRuns.register("task-live", "run-live", "deterministic", TaskTestFixtures.NOW);
        TaskLeaseHeartbeat heartbeat = new TaskLeaseHeartbeat(tasks, runs, activeRuns,
                new WorkerIdentity("worker-test"),
                new TaskTestFixtures.FakeRegistry(runtime("deterministic")),
                TaskTestFixtures.properties(3, java.time.Duration.ZERO,
                        java.time.Duration.ofSeconds(10), true, 4),
                TaskTestFixtures.CLOCK);

        StepVerifier.create(heartbeat.heartbeatOnce()).expectNext(1).verifyComplete();

        assertTrue(tasks.findById("task-live").block().leaseExpiresAt()
                .isAfter(TaskTestFixtures.NOW.plusSeconds(60)));
    }

    @Test
    void heartbeatAbortsRunWhenLeaseWasLost() {
        InMemoryDocumentStore store = new InMemoryDocumentStore();
        AgentTaskRepositoryImpl tasks = new AgentTaskRepositoryImpl(store);
        AgentRunRepositoryImpl runs = new AgentRunRepositoryImpl(store);
        ActiveRunRegistry activeRuns = new ActiveRunRegistry();
        tasks.create(TaskTestFixtures.task("task-lost", "user-a", TaskStatus.QUEUED)).block();
        tasks.markRunning("task-lost", "another-worker", TaskTestFixtures.NOW.plusSeconds(60),
                TaskTestFixtures.NOW).block();
        runs.create(new AgentRun("run-lost", "task-lost", null, "bot-1", "user-a",
                RunStatus.RUNNING, "deterministic", 1, null, null, Map.of(), Map.of(),
                TaskTestFixtures.NOW, null)).block();
        activeRuns.register("task-lost", "run-lost", "deterministic", TaskTestFixtures.NOW);
        TaskTestFixtures.FakeAgentRuntime runtime = runtime("deterministic");
        TaskLeaseHeartbeat heartbeat = new TaskLeaseHeartbeat(tasks, runs, activeRuns,
                new WorkerIdentity("worker-test"), new TaskTestFixtures.FakeRegistry(runtime),
                TaskTestFixtures.properties(3, java.time.Duration.ZERO,
                        java.time.Duration.ofSeconds(10), true, 4),
                TaskTestFixtures.CLOCK);

        StepVerifier.create(heartbeat.heartbeatOnce()).expectNext(0).verifyComplete();

        AgentRun run = runs.findById("run-lost").block();
        assertNotNull(run);
        assertEquals(RunStatus.CANCELLED, run.status());
        assertEquals(0, activeRuns.size());
        assertEquals(1, runtime.cancelledRuns().size());
    }

    private static TaskTestFixtures.FakeAgentRuntime runtime(String framework) {
        return new TaskTestFixtures.FakeAgentRuntime(framework,
                context -> reactor.core.publisher.Flux.empty());
    }
}