package com.example.grokbot.share;

import com.example.grokbot.artifact.ArtifactService;
import com.example.grokbot.artifact.domain.Artifact;
import com.example.grokbot.artifact.storage.ObjectStorage;
import com.example.grokbot.common.error.InvalidRequestException;
import com.example.grokbot.common.persistence.Collections;
import com.example.grokbot.common.util.Ids;
import com.example.grokbot.common.util.Texts;
import com.example.grokbot.infrastructure.config.AutoBotProperties;
import com.example.grokbot.infrastructure.persistence.DocumentStore;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;

/**
 * Publishes deliverables to a URL.
 *
 * <p>{@code local} (default) mints a token URL served by this application ({@code /share/{token}}).
 * {@code s3} copies the artifact bytes to the configured object storage and returns the public
 * bucket URL, which requires {@code grokbot.artifact.s3-public-base-url}.
 */
@Service
public class ArtifactShareService {

    private final DocumentStore documents;
    private final ArtifactService artifacts;
    private final ObjectStorage storage;
    private final AutoBotProperties properties;
    private final Clock clock;

    public ArtifactShareService(DocumentStore documents, ArtifactService artifacts,
            ObjectStorage storage, AutoBotProperties properties, Clock clock) {
        this.documents = documents;
        this.artifacts = artifacts;
        this.storage = storage;
        this.properties = properties;
        this.clock = clock;
    }

    public Mono<ArtifactShare> share(String userId, String artifactId, String mode) {
        return artifacts.get(userId, artifactId)
                .flatMap(artifact -> {
                    String effective = Texts.isBlank(mode)
                            ? properties.getArtifact().getShareMode() : mode.strip();
                    String normalized = effective.toLowerCase(Locale.ROOT);
                    return switch (normalized) {
                        case "s3" -> shareToS3(userId, artifact);
                        case "local" -> shareLocal(userId, artifact);
                        default -> Mono.error(new InvalidRequestException(
                                "Unsupported share mode '" + effective + "' (supported: local, s3)"));
                    };
                })
                .subscribeOn(Schedulers.boundedElastic());
    }

    public Flux<ArtifactShare> list(String userId, String artifactId) {
        return documents.find(Collections.ARTIFACT_SHARES,
                Map.of("userId", userId, "artifactId", artifactId),
                Map.of("createdAt", -1), 50, 0, ArtifactShare.class);
    }

    public Mono<ArtifactShare> find(String token) {
        return documents.findById(Collections.ARTIFACT_SHARES, token, ArtifactShare.class)
                .flatMap(optional -> optional.map(Mono::just).orElseGet(Mono::empty));
    }

    public Mono<Void> revoke(String userId, String artifactId, String token) {
        return documents.delete(Collections.ARTIFACT_SHARES,
                        Map.of("token", token, "userId", userId, "artifactId", artifactId))
                .then();
    }

    private Mono<ArtifactShare> shareLocal(String userId, Artifact artifact) {
        String base = baseUrl(properties.getArtifact().getPublicBaseUrl());
        String token = Ids.newId("share");
        String url = base + "/share/" + token;
        ArtifactShare share = new ArtifactShare(token, artifact.artifactId(), userId, "local", url,
                Instant.now(clock));
        return documents.save(Collections.ARTIFACT_SHARES, token, share);
    }

    private Mono<ArtifactShare> shareToS3(String userId, Artifact artifact) {
        if (!"s3".equalsIgnoreCase(storage.provider())) {
            return Mono.error(new InvalidRequestException(
                    "s3 share requires grokbot.artifact.storage=s3"));
        }
        String publicBase = properties.getArtifact().getS3PublicBaseUrl();
        if (Texts.isBlank(publicBase)) {
            return Mono.error(new InvalidRequestException(
                    "s3 share requires grokbot.artifact.s3-public-base-url"));
        }
        String token = Ids.newId("share");
        String key = "public/" + userId + "/" + artifact.artifactId() + "/" + artifact.name();
        return artifacts.download(userId, artifact.artifactId())
                .flatMap(bytes -> storage.put(key, bytes, artifact.mimeType()))
                .map(ignored -> {
                    String url = baseUrl(publicBase) + "/" + key;
                    return new ArtifactShare(token, artifact.artifactId(), userId, "s3", url,
                            Instant.now(clock));
                })
                .flatMap(share -> documents.save(Collections.ARTIFACT_SHARES, token, share));
    }

    private static String baseUrl(String value) {
        String base = Texts.isBlank(value) ? "http://localhost:8080" : value.strip();
        return base.endsWith("/") ? base.substring(0, base.length() - 1) : base;
    }
}
