package com.example.grokbot.task;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.example.grokbot.agent.domain.AgentExecutionContext;
import com.example.grokbot.agent.domain.AgentTask;
import com.example.grokbot.agent.domain.RunCheckpoint;
import com.example.grokbot.agent.factory.AgentFactory;
import com.example.grokbot.common.enums.TaskStatus;
import com.example.grokbot.infrastructure.persistence.InMemoryDocumentStore;
import com.example.grokbot.task.repository.RunCheckpointRepositoryImpl;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import reactor.test.StepVerifier;

/** Checkpoint resume metadata is injected into the runtime execution context. */
@Timeout(30)
class TaskExecutionContextFactoryTest {

    @Test
    void contextIncludesCheckpointResumeMetadata() {
        RunCheckpointRepositoryImpl checkpoints = new RunCheckpointRepositoryImpl(
                new InMemoryDocumentStore(), TaskTestFixtures.CLOCK);
        checkpoints.save(new RunCheckpoint("ckpt-9", "task-ctx", "run-old", 3,
                List.of("fs.read:1", "fs.write:2", "shell.exec:3"), null, null,
                Map.of("lastTool", "shell.exec"), TaskTestFixtures.NOW, TaskTestFixtures.NOW)).block();
        DefaultTaskExecutionContextFactory factory = new DefaultTaskExecutionContextFactory(
                checkpoints, (AgentFactory) null);
        AgentTask task = TaskTestFixtures.task("task-ctx", "user-a", TaskStatus.RUNNING, 2, 3);

        StepVerifier.create(factory.create(task, "run-new", "deterministic"))
                .assertNext(context -> {
                    assertEquals("task-ctx", context.taskId());
                    assertEquals("run-new", context.runId());
                    assertEquals("user-a", context.userId());
                    assertEquals("goal-1", context.goal());
                    assertEquals("deterministic", context.metadata().get("framework"));
                    assertEquals(2, context.metadata().get("attempt"));
                    assertEquals(3, context.metadata()
                            .get(DefaultTaskExecutionContextFactory.META_RESUME_FROM_STEP));
                    assertEquals(List.of("fs.read:1", "fs.write:2", "shell.exec:3"),
                            context.metadata()
                                    .get(DefaultTaskExecutionContextFactory.META_COMPLETED_STEPS));
                    assertEquals("ckpt-9", context.metadata()
                            .get(DefaultTaskExecutionContextFactory.META_CHECKPOINT_ID));
                    assertNotNull(context.agent());
                    assertNotNull(context.agent().agentId());
                })
                .verifyComplete();
    }

    @Test
    void contextWithoutCheckpointHasNoResumeHints() {
        RunCheckpointRepositoryImpl checkpoints = new RunCheckpointRepositoryImpl(
                new InMemoryDocumentStore(), TaskTestFixtures.CLOCK);
        DefaultTaskExecutionContextFactory factory = new DefaultTaskExecutionContextFactory(
                checkpoints, (AgentFactory) null);

        AgentExecutionContext context = factory
                .create(TaskTestFixtures.task("task-fresh", "user-a", TaskStatus.RUNNING),
                        "run-1", "deterministic")
                .block();
        assertNotNull(context);
        assertTrue(!context.metadata().containsKey(
                DefaultTaskExecutionContextFactory.META_RESUME_FROM_STEP));
    }
}