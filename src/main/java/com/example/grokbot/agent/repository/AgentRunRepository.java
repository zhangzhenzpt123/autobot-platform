package com.example.grokbot.agent.repository;

import com.example.grokbot.agent.domain.AgentRun;
import com.example.grokbot.common.enums.RunStatus;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

/** Persistence port for execution attempts. */
public interface AgentRunRepository {

    Mono<AgentRun> create(AgentRun run);

    Mono<AgentRun> findById(String runId);

    Flux<AgentRun> findByTask(String taskId);

    Mono<AgentRun> complete(String runId, RunStatus status, String output, String error,
            java.util.Map<String, Object> usage, java.time.Instant now);

    Mono<Boolean> updateCheckpoint(String runId, java.util.Map<String, Object> checkpoint,
            java.time.Instant now);
}
