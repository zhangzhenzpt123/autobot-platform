package com.example.grokbot.task;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.example.grokbot.task.queue.InMemoryTaskQueue;
import com.example.grokbot.task.queue.TaskQueueWorker;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import reactor.test.StepVerifier;

/** Queue adapter semantics and the polling worker. */
@Timeout(30)
class TaskQueueWorkerTest {

    @Test
    void inMemoryQueueDeduplicatesWhilePending() {
        InMemoryTaskQueue queue = new InMemoryTaskQueue();
        queue.enqueue("task-1").block();
        queue.enqueue("task-1").block();
        queue.enqueue("task-2").block();

        assertEquals(2L, queue.size().block());
        assertEquals("task-1", queue.dequeue().block());
        assertEquals("task-2", queue.dequeue().block());
        StepVerifier.create(queue.dequeue()).verifyComplete();

        queue.enqueue("task-1").block();
        assertEquals("task-1", queue.dequeue().block());
    }

    @Test
    void workerDispatchesEveryDequeuedTask() {
        InMemoryTaskQueue queue = new InMemoryTaskQueue();
        TaskTestFixtures.RecordingDispatcher dispatcher = new TaskTestFixtures.RecordingDispatcher();
        TaskQueueWorker worker = new TaskQueueWorker(queue, dispatcher,
                TaskTestFixtures.properties(3, Duration.ZERO, Duration.ofSeconds(10), true, 3));
        queue.enqueue("task-1").block();
        queue.enqueue("task-2").block();

        StepVerifier.create(worker.pollOnce())
                .expectNext(2)
                .verifyComplete();

        assertEquals(List.of("task-1", "task-2"),
                dispatcher.dispatched().stream().sorted().toList());
        assertEquals(0L, queue.size().block());
        assertFalse(worker.running());
    }

    @Test
    void workerReturnsZeroOnEmptyQueue() {
        TaskQueueWorker worker = new TaskQueueWorker(new InMemoryTaskQueue(),
                new TaskTestFixtures.RecordingDispatcher(),
                TaskTestFixtures.properties(3, Duration.ZERO, Duration.ofSeconds(10), true, 3));

        StepVerifier.create(worker.pollOnce()).expectNext(0).verifyComplete();
    }

    @Test
    void blankTaskIdsAreIgnored() {
        InMemoryTaskQueue queue = new InMemoryTaskQueue();
        queue.enqueue(" ").block();
        queue.enqueue(null).block();
        assertEquals(0L, queue.size().block());
        assertTrue(queue.dequeue().blockOptional().isEmpty());
    }
}