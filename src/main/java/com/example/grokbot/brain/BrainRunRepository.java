package com.example.grokbot.brain;

import com.example.grokbot.common.persistence.Collections;
import com.example.grokbot.infrastructure.persistence.DocumentStore;
import java.util.Map;
import java.util.Optional;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

/** Persistence adapter for Brain Bot runs. */
@Component
public class BrainRunRepository {

    private final DocumentStore documents;

    public BrainRunRepository(DocumentStore documents) {
        this.documents = documents;
    }

    public Mono<BrainRun> save(BrainRun run) {
        return documents.save(Collections.BRAIN_RUNS, run.brainRunId(), run);
    }

    public Mono<Optional<BrainRun>> findById(String brainRunId) {
        return documents.findById(Collections.BRAIN_RUNS, brainRunId, BrainRun.class);
    }

    public Flux<BrainRun> findByUser(String userId, int limit) {
        return documents.find(Collections.BRAIN_RUNS, Map.of("userId", userId),
                Map.of("createdAt", -1), limit, 0, BrainRun.class);
    }
}
