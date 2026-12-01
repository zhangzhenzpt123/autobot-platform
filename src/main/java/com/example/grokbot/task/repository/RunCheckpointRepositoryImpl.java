package com.example.grokbot.task.repository;

import com.example.grokbot.agent.domain.RunCheckpoint;
import com.example.grokbot.agent.repository.RunCheckpointRepository;
import com.example.grokbot.common.persistence.Collections;
import com.example.grokbot.infrastructure.persistence.DocumentStore;
import java.time.Clock;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Mono;

/**
 * {@link RunCheckpointRepository} adapter backed by {@link DocumentStore}.
 *
 * <p>Checkpoints are immutable step snapshots; "latest" is resolved by the highest step index and
 * then by the most recent update so recovery always resumes from the last completed step.
 *
 * <p>Collections: {@link Collections#TASK_CHECKPOINTS}.
 */
@Component
public class RunCheckpointRepositoryImpl implements RunCheckpointRepository {

    private static final String COLLECTION = Collections.TASK_CHECKPOINTS;

    private final DocumentStore store;
    private final Clock clock;

    public RunCheckpointRepositoryImpl(DocumentStore store, Clock clock) {
        this.store = store;
        this.clock = clock;
    }

    @Override
    public Mono<RunCheckpoint> save(RunCheckpoint checkpoint) {
        Instant now = Instant.now(clock);
        RunCheckpoint stamped = new RunCheckpoint(
                checkpoint.checkpointId(),
                checkpoint.taskId(),
                checkpoint.runId(),
                checkpoint.stepIndex(),
                checkpoint.completedSteps(),
                checkpoint.pendingToolCallId(),
                checkpoint.pendingApprovalId(),
                checkpoint.state(),
                checkpoint.createdAt() == null ? now : checkpoint.createdAt(),
                now);
        return store.save(COLLECTION, stamped.checkpointId(), TaskDocuments.checkpoint(stamped))
                .thenReturn(stamped);
    }

    @Override
    public Mono<RunCheckpoint> findLatestByTask(String taskId) {
        return latest(Map.of("taskId", taskId));
    }

    @Override
    public Mono<RunCheckpoint> findLatestByRun(String runId) {
        return latest(Map.of("runId", runId));
    }

    private Mono<RunCheckpoint> latest(Map<String, Object> filter) {
        Map<String, Object> sort = new LinkedHashMap<>();
        sort.put("stepIndex", -1);
        sort.put("updatedAt", -1);
        return store.<Map>find(COLLECTION, filter, sort, 1, 0, Map.class)
                .next()
                .map(TaskDocuments::checkpoint);
    }
}
