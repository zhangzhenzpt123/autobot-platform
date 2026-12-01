package com.example.grokbot.agent.repository;

import com.example.grokbot.agent.domain.RunCheckpoint;
import reactor.core.publisher.Mono;

/** Durable checkpoint store used by task recovery. */
public interface RunCheckpointRepository {

    Mono<RunCheckpoint> save(RunCheckpoint checkpoint);

    Mono<RunCheckpoint> findLatestByTask(String taskId);

    Mono<RunCheckpoint> findLatestByRun(String runId);
}
