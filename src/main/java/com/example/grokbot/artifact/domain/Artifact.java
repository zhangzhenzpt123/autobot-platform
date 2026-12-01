package com.example.grokbot.artifact.domain;

import com.example.grokbot.common.enums.ArtifactType;
import java.time.Instant;
import java.util.Map;

/** Persisted work product metadata (bytes live in object storage). */
public record Artifact(
        String artifactId,
        String userId,
        String botId,
        String taskId,
        String runId,
        String name,
        String mimeType,
        ArtifactType type,
        long sizeBytes,
        String storageKey,
        int version,
        String checksum,
        Map<String, Object> metadata,
        Instant createdAt,
        Instant updatedAt) {

    public Artifact {
        metadata = metadata == null ? Map.of() : Map.copyOf(metadata);
        type = type == null ? ArtifactType.OTHER : type;
    }
}
