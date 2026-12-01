package com.example.grokbot.artifact.repository;

import com.example.grokbot.artifact.domain.Artifact;
import com.example.grokbot.common.persistence.Collections;
import com.example.grokbot.infrastructure.persistence.DocumentStore;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

/** {@link ArtifactRepository} backed by the shared {@link DocumentStore} (collection {@code artifacts}). */
@Component
public class DocumentArtifactRepository implements ArtifactRepository {

    private final DocumentStore store;

    public DocumentArtifactRepository(DocumentStore store) {
        this.store = store;
    }

    @Override
    public Mono<Artifact> save(Artifact artifact) {
        return store.save(Collections.ARTIFACTS, artifact.artifactId(), artifact);
    }

    @Override
    public Mono<Artifact> findById(String artifactId) {
        return store.findById(Collections.ARTIFACTS, artifactId, Artifact.class)
                .flatMap(optional -> optional.map(Mono::just).orElseGet(Mono::empty));
    }

    @Override
    public Mono<Artifact> findById(String userId, String artifactId) {
        return findById(artifactId)
                .filter(artifact -> userId != null && userId.equals(artifact.userId()));
    }

    @Override
    public Flux<Artifact> findByTask(String taskId) {
        if (taskId == null || taskId.isBlank()) {
            return Flux.empty();
        }
        return store.find(Collections.ARTIFACTS, Map.of("taskId", taskId),
                Map.of("createdAt", 1), 200, 0, Artifact.class);
    }

    @Override
    public Flux<Artifact> findByBot(String userId, String botId, int limit, int offset) {
        Map<String, Object> filter = new LinkedHashMap<>();
        filter.put("userId", userId);
        if (botId != null && !botId.isBlank()) {
            filter.put("botId", botId);
        }
        return store.find(Collections.ARTIFACTS, filter, Map.of("createdAt", -1),
                limit <= 0 ? 50 : Math.min(limit, 200), Math.max(0, offset), Artifact.class);
    }
}
