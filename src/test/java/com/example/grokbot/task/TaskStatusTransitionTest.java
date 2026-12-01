package com.example.grokbot.task;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.example.grokbot.common.enums.TaskStatus;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

/** Guards the task state machine contract (the dispatcher and recovery rely on it). */
@Timeout(30)
class TaskStatusTransitionTest {

    @Test
    void createdCanOnlyBeQueuedCancelledExpiredOrFailed() {
        assertTrue(TaskStatus.CREATED.canTransitionTo(TaskStatus.QUEUED));
        assertTrue(TaskStatus.CREATED.canTransitionTo(TaskStatus.CANCELLED));
        assertFalse(TaskStatus.CREATED.canTransitionTo(TaskStatus.RUNNING));
        assertFalse(TaskStatus.CREATED.canTransitionTo(TaskStatus.SUCCEEDED));
    }

    @Test
    void queuedCanBeClaimedRetriedCancelledOrFailed() {
        assertTrue(TaskStatus.QUEUED.canTransitionTo(TaskStatus.RUNNING));
        assertTrue(TaskStatus.QUEUED.canTransitionTo(TaskStatus.RETRYING));
        assertTrue(TaskStatus.QUEUED.canTransitionTo(TaskStatus.CANCELLED));
        assertFalse(TaskStatus.QUEUED.canTransitionTo(TaskStatus.SUCCEEDED));
    }

    @Test
    void runningCanWaitRetrySucceedFailOrCancel() {
        for (TaskStatus target : Set.of(TaskStatus.WAITING_APPROVAL, TaskStatus.WAITING_CHILDREN,
                TaskStatus.RETRYING, TaskStatus.SUCCEEDED, TaskStatus.FAILED,
                TaskStatus.CANCELLED)) {
            assertTrue(TaskStatus.RUNNING.canTransitionTo(target), "RUNNING -> " + target);
        }
        assertTrue(TaskStatus.RUNNING.canTransitionTo(TaskStatus.PAUSED));
        assertFalse(TaskStatus.RUNNING.canTransitionTo(TaskStatus.QUEUED));
    }

    @Test
    void terminalStatusesHaveNoOutgoingTransitionExceptFailedRetry() {
        for (TaskStatus terminal : Set.of(TaskStatus.SUCCEEDED, TaskStatus.CANCELLED,
                TaskStatus.EXPIRED)) {
            assertTrue(terminal.isTerminal());
            assertTrue(terminal.canTransitionTo(TaskStatus.CREATED) == false);
            for (TaskStatus target : TaskStatus.values()) {
                assertFalse(terminal.canTransitionTo(target), terminal + " -> " + target);
            }
        }
        assertTrue(TaskStatus.FAILED.isTerminal());
        assertTrue(TaskStatus.FAILED.canTransitionTo(TaskStatus.RETRYING));
    }

    @Test
    void activeStatusesAreTheNonTerminalExecutionStatuses() {
        assertTrue(TaskStatus.QUEUED.isActive());
        assertTrue(TaskStatus.RUNNING.isActive());
        assertTrue(TaskStatus.WAITING_APPROVAL.isActive());
        assertTrue(TaskStatus.WAITING_CHILDREN.isActive());
        assertTrue(TaskStatus.RETRYING.isActive());
        assertTrue(TaskStatus.PAUSED.isActive());
        assertTrue(TaskStatus.PAUSED.canTransitionTo(TaskStatus.QUEUED));
        assertTrue(TaskStatus.PAUSED.canTransitionTo(TaskStatus.CANCELLED));
        assertFalse(TaskStatus.PAUSED.isTerminal());
        assertFalse(TaskStatus.CREATED.isActive());
        assertFalse(TaskStatus.SUCCEEDED.isActive());
        assertFalse(TaskStatus.FAILED.isActive());
    }
}