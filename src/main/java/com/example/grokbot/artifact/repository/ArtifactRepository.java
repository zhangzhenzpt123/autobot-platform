package com.example.grokbot.artifact.repository;

import com.example.grokbot.artifact.domain.Artifact;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

/** Persistence port for artifact metadata. */
public interface ArtifactRepository {

    Mono<Artifact> save(Artifact artifact);

    Mono<Artifact> findById(String artifactId);

    Mono<Artifact> findById(String userId, String artifactId);

    Flux<Artifact> findByTask(String taskId);

    Flux<Artifact> findByBot(String userId, String botId, int limit, int offset);
}
