package com.example.grokbot.task.repository;

import com.example.grokbot.agent.domain.AgentRun;
import com.example.grokbot.agent.repository.AgentRunRepository;
import com.example.grokbot.common.enums.RunStatus;
import com.example.grokbot.common.error.NotFoundException;
import com.example.grokbot.common.persistence.Collections;
import com.example.grokbot.infrastructure.persistence.DocumentStore;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

/**
 * {@link AgentRunRepository} adapter backed by {@link DocumentStore}.
 *
 * <p>Runs are append-only attempts; only their terminal state and checkpoint change. Completion is
 * a conditional update so two concurrent completions cannot resurrect a finished run.
 *
 * <p>Collections: {@link Collections#AGENT_RUNS}.
 */
@Component
public class AgentRunRepositoryImpl implements AgentRunRepository {

    private static final String COLLECTION = Collections.AGENT_RUNS;

    private final DocumentStore store;

    public AgentRunRepositoryImpl(DocumentStore store) {
        this.store = store;
    }

    @Override
    public Mono<AgentRun> create(AgentRun run) {
        return store.save(COLLECTION, run.runId(), TaskDocuments.run(run)).thenReturn(run);
    }

    @Override
    public Mono<AgentRun> findById(String runId) {
        return store.<Map>findById(COLLECTION, runId, Map.class)
                .flatMap(found -> found.<Mono<AgentRun>>map(doc -> Mono.just(TaskDocuments.run(doc)))
                        .orElseGet(Mono::empty));
    }

    @Override
    public Flux<AgentRun> findByTask(String taskId) {
        Map<String, Object> filter = new LinkedHashMap<>();
        filter.put("taskId", taskId);
        Map<String, Object> sort = new LinkedHashMap<>();
        sort.put("startedAt", 1);
        return store.<Map>find(COLLECTION, filter, sort, 0, 0, Map.class)
                .map(TaskDocuments::run);
    }

    @Override
    public Mono<AgentRun> complete(String runId, RunStatus status, String output, String error,
            Map<String, Object> usage, Instant now) {
        Map<String, Object> filter = new LinkedHashMap<>();
        filter.put("runId", runId);
        filter.put("status", Map.of("$in", java.util.List.of(
                RunStatus.CREATED.name(), RunStatus.RUNNING.name(),
                RunStatus.WAITING_TOOL.name(), RunStatus.WAITING_APPROVAL.name())));
        Map<String, Object> set = new LinkedHashMap<>();
        set.put("status", status == null ? RunStatus.COMPLETED.name() : status.name());
        set.put("output", output);
        set.put("error", error);
        set.put("usage", usage == null ? Map.of() : usage);
        set.put("finishedAt", TaskDocuments.millis(now));
        Map<String, Object> update = new LinkedHashMap<>();
        update.put("$set", set);
        return store.updateFirst(COLLECTION, filter, update)
                .flatMap(updated -> updated ? findById(runId)
                        : Mono.error(new NotFoundException("agent-run", runId)));
    }

    @Override
    public Mono<Boolean> updateCheckpoint(String runId, Map<String, Object> checkpoint, Instant now) {
        Map<String, Object> filter = new LinkedHashMap<>();
        filter.put("runId", runId);
        Map<String, Object> set = new LinkedHashMap<>();
        set.put("checkpoint", checkpoint == null ? Map.of() : checkpoint);
        set.put("updatedAt", TaskDocuments.millis(now));
        Map<String, Object> update = new LinkedHashMap<>();
        update.put("$set", set);
        return store.updateFirst(COLLECTION, filter, update);
    }
}
