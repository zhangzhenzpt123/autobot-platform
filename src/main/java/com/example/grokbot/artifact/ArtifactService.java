package com.example.grokbot.artifact;

import com.example.grokbot.artifact.domain.Artifact;
import java.util.List;
import java.util.Map;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

/** Artifact lifecycle: create from bytes, list, download, version. */
public interface ArtifactService {

    Mono<Artifact> create(ArtifactCreateCommand command);

    Mono<Artifact> get(String userId, String artifactId);

    Flux<Artifact> findByTask(String userId, String taskId);

    Flux<Artifact> findByBot(String userId, String botId, int limit, int offset);

    Mono<byte[]> download(String userId, String artifactId);

    Mono<Artifact> newVersion(String userId, String artifactId, byte[] content, Map<String, Object> metadata);

    record ArtifactCreateCommand(
            String userId,
            String botId,
            String taskId,
            String runId,
            String name,
            String mimeType,
            com.example.grokbot.common.enums.ArtifactType type,
            byte[] content,
            Map<String, Object> metadata) {
        public ArtifactCreateCommand {
            metadata = metadata == null ? Map.of() : Map.copyOf(metadata);
        }
    }
}
