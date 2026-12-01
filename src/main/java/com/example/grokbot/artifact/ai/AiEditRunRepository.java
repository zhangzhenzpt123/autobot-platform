package com.example.grokbot.artifact.ai;

import com.example.grokbot.common.persistence.Collections;
import com.example.grokbot.infrastructure.persistence.DocumentStore;
import java.util.Optional;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Mono;

/** Persistence adapter for AI artifact edit runs. */
@Component
public class AiEditRunRepository {

    private final DocumentStore documents;

    public AiEditRunRepository(DocumentStore documents) {
        this.documents = documents;
    }

    public Mono<AiEditRun> save(AiEditRun run) {
        return documents.save(Collections.AI_EDIT_RUNS, run.editId(), run);
    }

    public Mono<Optional<AiEditRun>> findById(String editId) {
        return documents.findById(Collections.AI_EDIT_RUNS, editId, AiEditRun.class);
    }
}
