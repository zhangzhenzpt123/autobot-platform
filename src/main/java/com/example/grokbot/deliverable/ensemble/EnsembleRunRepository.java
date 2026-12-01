package com.example.grokbot.deliverable.ensemble;

import com.example.grokbot.common.persistence.Collections;
import com.example.grokbot.infrastructure.persistence.DocumentStore;
import java.util.Map;
import java.util.Optional;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

/** Persistence adapter for ensemble runs (memory or MongoDB through DocumentStore). */
@Component
public class EnsembleRunRepository {

    private final DocumentStore documents;

    public EnsembleRunRepository(DocumentStore documents) {
        this.documents = documents;
    }

    public Mono<EnsembleRun> save(EnsembleRun run) {
        return documents.save(Collections.ENSEMBLE_RUNS, run.ensembleId(), run);
    }

    public Mono<Optional<EnsembleRun>> findById(String ensembleId) {
        return documents.findById(Collections.ENSEMBLE_RUNS, ensembleId, EnsembleRun.class);
    }

    public Flux<EnsembleRun> findByUser(String userId, int limit) {
        return documents.find(Collections.ENSEMBLE_RUNS, Map.of("userId", userId),
                Map.of("createdAt", -1), limit, 0, EnsembleRun.class);
    }

    public Flux<EnsembleRun> findRunning() {
        return documents.find(Collections.ENSEMBLE_RUNS, Map.of("status", "RUNNING"),
                Map.of("createdAt", 1), 50, 0, EnsembleRun.class);
    }
}
