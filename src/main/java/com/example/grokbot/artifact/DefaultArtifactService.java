package com.example.grokbot.artifact;

import com.example.grokbot.artifact.domain.Artifact;
import com.example.grokbot.artifact.repository.ArtifactRepository;
import com.example.grokbot.artifact.storage.ObjectStorage;
import com.example.grokbot.common.enums.ArtifactType;
import com.example.grokbot.common.enums.MemoryLayer;
import com.example.grokbot.common.enums.MemoryType;
import com.example.grokbot.common.enums.PlatformEventType;
import com.example.grokbot.common.error.InvalidRequestException;
import com.example.grokbot.common.error.NotFoundException;
import com.example.grokbot.common.util.Ids;
import com.example.grokbot.event.EventPayloadKeys;
import com.example.grokbot.event.PlatformEventService;
import com.example.grokbot.event.domain.PlatformEvent;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Instant;
import com.example.grokbot.memory.MemoryWriteService;
import com.example.grokbot.memory.domain.MemoryWriteCommand;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;

/**
 * Default artifact lifecycle service: content is written to {@link ObjectStorage}, metadata plus a
 * SHA-256 checksum and version are persisted, and an {@code ARTIFACT_CREATED} event is published.
 * Every read is tenant scoped by {@code userId}.
 */
@Component
public class DefaultArtifactService implements ArtifactService {

    private static final Logger log = LoggerFactory.getLogger(DefaultArtifactService.class);
    private static final String DEFAULT_MIME = "application/octet-stream";

    private final ArtifactRepository artifactRepository;
    private final ObjectStorage objectStorage;
    private final Optional<PlatformEventService> events;
    private final Optional<Clock> clock;
    private ObjectProvider<MemoryWriteService> memoryWriteService;

    public DefaultArtifactService(ArtifactRepository artifactRepository, ObjectStorage objectStorage,
            Optional<PlatformEventService> events, Optional<Clock> clock) {
        this.artifactRepository = artifactRepository;
        this.objectStorage = objectStorage;
        this.events = events;
        this.clock = clock;
    }

    /** Optional so the artifact module stays usable without the memory engine (tests, slices). */
    @Autowired(required = false)
    public void setMemoryWriteService(ObjectProvider<MemoryWriteService> memoryWriteService) {
        this.memoryWriteService = memoryWriteService;
    }

    @Override
    public Mono<Artifact> create(ArtifactCreateCommand command) {
        return Mono.defer(() -> {
            if (command == null || command.userId() == null || command.userId().isBlank()) {
                return Mono.error(new InvalidRequestException("artifact userId is required"));
            }
            Instant now = now();
            byte[] content = command.content() == null ? new byte[0] : command.content();
            String artifactId = Ids.newId("art");
            String name = command.name() == null || command.name().isBlank()
                    ? "artifact-" + artifactId.substring(artifactId.length() - 6) : command.name();
            String mimeType = command.mimeType() == null || command.mimeType().isBlank()
                    ? guessMimeType(name) : command.mimeType();
            ArtifactType type = resolveType(command.type(), mimeType, name);
            String checksum = sha256Hex(content);
            String storageKey = storageKeyFor(command.userId(), artifactId, 1, name);
            return objectStorage.put(storageKey, content, mimeType)
                    .flatMap(key -> artifactRepository.save(new Artifact(artifactId, command.userId(),
                            command.botId(), command.taskId(), command.runId(), name, mimeType, type,
                            content.length, key, 1, checksum, command.metadata(), now, now)))
                    .flatMap(this::emitCreated);
        });
    }

    @Override
    public Mono<Artifact> get(String userId, String artifactId) {
        if (userId == null || userId.isBlank()) {
            return Mono.error(new InvalidRequestException("userId is required"));
        }
        return artifactRepository.findById(userId, artifactId)
                .switchIfEmpty(Mono.error(new NotFoundException("artifact", artifactId)));
    }

    @Override
    public Flux<Artifact> findByTask(String userId, String taskId) {
        if (userId == null || userId.isBlank()) {
            return Flux.error(new InvalidRequestException("userId is required"));
        }
        if (taskId == null || taskId.isBlank()) {
            return Flux.empty();
        }
        return artifactRepository.findByTask(taskId)
                .filter(artifact -> userId.equals(artifact.userId()));
    }

    @Override
    public Flux<Artifact> findByBot(String userId, String botId, int limit, int offset) {
        if (userId == null || userId.isBlank()) {
            return Flux.error(new InvalidRequestException("userId is required"));
        }
        String botFilter = botId == null || botId.isBlank() ? null : botId;
        return artifactRepository.findByBot(userId, botFilter, limit, offset);
    }

    @Override
    public Mono<byte[]> download(String userId, String artifactId) {
        return get(userId, artifactId).flatMap(artifact -> objectStorage.get(artifact.storageKey()));
    }

    @Override
    public Mono<Artifact> newVersion(String userId, String artifactId, byte[] content,
            Map<String, Object> metadata) {
        return get(userId, artifactId).flatMap(existing -> {
            byte[] bytes = content == null ? new byte[0] : content;
            Instant now = now();
            int version = existing.version() + 1;
            String checksum = sha256Hex(bytes);
            String storageKey = storageKeyFor(existing.userId(), existing.artifactId(), version,
                    existing.name());
            Map<String, Object> mergedMetadata = new LinkedHashMap<>(existing.metadata());
            if (metadata != null) {
                mergedMetadata.putAll(metadata);
            }
            return objectStorage.put(storageKey, bytes, existing.mimeType())
                    .flatMap(key -> artifactRepository.save(new Artifact(existing.artifactId(),
                            existing.userId(), existing.botId(), existing.taskId(), existing.runId(),
                            existing.name(), existing.mimeType(), existing.type(), bytes.length, key,
                            version, checksum, mergedMetadata, existing.createdAt(), now)))
                    .flatMap(this::emitCreated);
        });
    }

    private Mono<Artifact> emitCreated(Artifact artifact) {
        rememberArtifact(artifact);
        if (events.isEmpty()) {
            return Mono.just(artifact);
        }
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put(EventPayloadKeys.ARTIFACT_ID, artifact.artifactId());
        payload.put("name", artifact.name());
        payload.put("mimeType", artifact.mimeType());
        payload.put("sizeBytes", artifact.sizeBytes());
        payload.put("version", artifact.version());
        payload.put("checksum", artifact.checksum());
        payload.put("artifactType", artifact.type().name());
        if (artifact.taskId() != null) {
            payload.put(EventPayloadKeys.TASK_ID, artifact.taskId());
        }
        if (artifact.botId() != null) {
            payload.put(EventPayloadKeys.BOT_ID, artifact.botId());
        }
        return events.get()
                .emit(artifact.userId(), artifact.botId(), artifact.taskId(), artifact.runId(), null,
                        null, PlatformEventType.ARTIFACT_CREATED, payload)
                .onErrorResume(error -> {
                    log.warn("Unable to publish ARTIFACT_CREATED for {}: {}", artifact.artifactId(),
                            error.getMessage());
                    return Mono.<PlatformEvent>empty();
                })
                .thenReturn(artifact);
    }

    /**
     * Registers the deliverable as an L4 memory. The prompt gets a compact reference (name,
     * artifactId, version, mime) that survives across conversations; the bytes stay in object
     * storage and are only fetched when the model explicitly needs them.
     */
    private void rememberArtifact(Artifact artifact) {
        MemoryWriteService memory = memoryWriteService == null ? null
                : memoryWriteService.getIfAvailable();
        if (memory == null) {
            return;
        }
        Map<String, Object> metadata = new LinkedHashMap<>();
        metadata.put("source", "artifact");
        metadata.put("confidence", 0.9);
        metadata.put("artifactId", artifact.artifactId());
        metadata.put("mimeType", artifact.mimeType());
        metadata.put("artifactType", artifact.type() == null ? "OTHER" : artifact.type().name());
        metadata.put("version", artifact.version());
        if (artifact.taskId() != null) {
            metadata.put("taskId", artifact.taskId());
        }
        String content = "交付物：" + artifact.name() + "（artifactId=" + artifact.artifactId()
                + "，mime=" + artifact.mimeType() + "，version=" + artifact.version()
                + "，size=" + artifact.sizeBytes() + " bytes）";
        MemoryWriteCommand command = new MemoryWriteCommand(artifact.userId(), artifact.botId(),
                null, null, artifact.taskId(), MemoryType.PROJECT_CONTEXT, MemoryLayer.ARTIFACT,
                content, artifact.name(), List.of("artifact", "deliverable"), metadata, 0.45,
                "artifact");
        memory.remember(command)
                .subscribeOn(Schedulers.boundedElastic())
                .subscribe(ignored -> {
                }, error -> log.debug("L4 artifact memory registration failed for {}: {}",
                        artifact.artifactId(), error.toString()));
    }

    private static String storageKeyFor(String userId, String artifactId, int version, String name) {
        return "artifacts/" + safeSegment(userId) + "/" + artifactId + "/v" + version + "/"
                + safeSegment(name);
    }

    private static String safeSegment(String value) {
        String candidate = value == null ? "" : value.strip().replaceAll("[^A-Za-z0-9._-]+", "_");
        candidate = candidate.replaceAll("^[._]+", "");
        if (candidate.isEmpty()) {
            candidate = "unnamed";
        }
        return candidate.length() > 96 ? candidate.substring(0, 96) : candidate;
    }

    private static ArtifactType resolveType(ArtifactType requested, String mimeType, String name) {
        if (requested != null && requested != ArtifactType.OTHER) {
            return requested;
        }
        String mime = mimeType == null ? "" : mimeType.toLowerCase(Locale.ROOT);
        String lowerName = name == null ? "" : name.toLowerCase(Locale.ROOT);
        if (mime.startsWith("image/")) {
            return ArtifactType.IMAGE;
        }
        if (mime.contains("json") || mime.contains("csv") || mime.contains("spreadsheet")
                || mime.contains("yaml") || mime.contains("xml")) {
            return ArtifactType.DATA;
        }
        if (mime.startsWith("text/") && (lowerName.endsWith(".java") || lowerName.endsWith(".py")
                || lowerName.endsWith(".js") || lowerName.endsWith(".ts")
                || lowerName.endsWith(".go") || lowerName.endsWith(".rs")
                || lowerName.endsWith(".c") || lowerName.endsWith(".cpp")
                || mime.contains("javascript"))) {
            return ArtifactType.CODE;
        }
        if (mime.contains("pdf") || mime.contains("word") || mime.contains("officedocument")
                || mime.contains("markdown") || mime.startsWith("text/")) {
            return ArtifactType.DOCUMENT;
        }
        if (lowerName.contains("report") || lowerName.endsWith(".md")) {
            return ArtifactType.REPORT;
        }
        return ArtifactType.OTHER;
    }

    private static String guessMimeType(String name) {
        String lower = name == null ? "" : name.toLowerCase(Locale.ROOT);
        if (lower.endsWith(".json")) {
            return "application/json";
        }
        if (lower.endsWith(".md")) {
            return "text/markdown";
        }
        if (lower.endsWith(".txt") || lower.endsWith(".log")) {
            return "text/plain";
        }
        if (lower.endsWith(".csv")) {
            return "text/csv";
        }
        if (lower.endsWith(".html") || lower.endsWith(".htm")) {
            return "text/html";
        }
        if (lower.endsWith(".png")) {
            return "image/png";
        }
        if (lower.endsWith(".jpg") || lower.endsWith(".jpeg")) {
            return "image/jpeg";
        }
        if (lower.endsWith(".pdf")) {
            return "application/pdf";
        }
        return DEFAULT_MIME;
    }

    private static String sha256Hex(byte[] content) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] bytes = digest.digest(content == null ? new byte[0] : content);
            StringBuilder builder = new StringBuilder(bytes.length * 2);
            for (byte value : bytes) {
                builder.append(Character.forDigit((value >> 4) & 0xF, 16));
                builder.append(Character.forDigit(value & 0xF, 16));
            }
            return builder.toString();
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 is not available", ex);
        }
    }

    private Instant now() {
        return Instant.now(clock.orElse(Clock.systemUTC()));
    }
}
