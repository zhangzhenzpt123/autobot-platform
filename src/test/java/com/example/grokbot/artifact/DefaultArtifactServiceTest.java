package com.example.grokbot.artifact;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.example.grokbot.artifact.domain.Artifact;
import com.example.grokbot.artifact.repository.DocumentArtifactRepository;
import com.example.grokbot.artifact.storage.LocalObjectStorage;
import com.example.grokbot.common.enums.ArtifactType;
import com.example.grokbot.common.enums.PlatformEventType;
import com.example.grokbot.common.error.NotFoundException;
import com.example.grokbot.event.PlatformEventService;
import com.example.grokbot.event.domain.PlatformEvent;
import com.example.grokbot.infrastructure.config.AutoBotProperties;
import com.example.grokbot.common.enums.MemoryLayer;
import com.example.grokbot.infrastructure.persistence.InMemoryDocumentStore;
import com.example.grokbot.memory.MemoryWriteService;
import com.example.grokbot.memory.domain.AgentMemory;
import com.example.grokbot.memory.domain.MemoryQuery;
import com.example.grokbot.memory.domain.MemoryScope;
import com.example.grokbot.memory.domain.MemoryWriteCommand;
import com.example.grokbot.tool.TestProviders;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.Path;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

class DefaultArtifactServiceTest {

    private static final Instant NOW = Instant.parse("2026-01-01T00:00:00Z");

    @TempDir
    Path tempDir;

    private DefaultArtifactService service;
    private RecordingEvents events;

    @BeforeEach
    void setUp() {
        AutoBotProperties properties = new AutoBotProperties();
        properties.getArtifact().setLocalRoot(tempDir.resolve("objects").toString());
        DocumentArtifactRepository repository = new DocumentArtifactRepository(
                new InMemoryDocumentStore());
        LocalObjectStorage storage = new LocalObjectStorage(properties);
        events = new RecordingEvents();
        service = new DefaultArtifactService(repository, storage, Optional.of(events),
                Optional.of(Clock.fixed(NOW, ZoneOffset.UTC)));
    }

    @Test
    void createPersistsMetadataAndStoresContent() {
        byte[] content = "hello artifact".getBytes(StandardCharsets.UTF_8);

        Artifact artifact = service.create(command("u1", "b1", "t1", "notes.txt", "text/plain",
                null, content)).block();

        assertThat(artifact).isNotNull();
        assertThat(artifact.artifactId()).startsWith("art_");
        assertThat(artifact.version()).isEqualTo(1);
        assertThat(artifact.sizeBytes()).isEqualTo(content.length);
        assertThat(artifact.checksum()).isEqualTo(sha256(content));
        assertThat(artifact.storageKey()).startsWith("artifacts/u1/");
        assertThat(artifact.type()).isEqualTo(ArtifactType.DOCUMENT);
        assertThat(service.download("u1", artifact.artifactId()).block()).isEqualTo(content);
        assertThat(events.types).containsExactly(PlatformEventType.ARTIFACT_CREATED);
    }

    @Test
    void typeIsInferredFromMimeAndName() {
        Artifact image = service.create(command("u1", null, null, "chart.png", "image/png", null,
                new byte[] {1, 2, 3})).block();
        Artifact report = service.create(command("u1", null, null, "report.md",
                "application/octet-stream", null, "x".getBytes(StandardCharsets.UTF_8))).block();

        assertThat(image.type()).isEqualTo(ArtifactType.IMAGE);
        assertThat(report.type()).isEqualTo(ArtifactType.REPORT);
    }

    @Test
    void readsAreTenantScoped() {
        Artifact artifact = service.create(command("u1", "b1", "t1", "a.txt", "text/plain", null,
                "x".getBytes(StandardCharsets.UTF_8))).block();

        assertThatThrownBy(() -> service.get("u2", artifact.artifactId()).block())
                .isInstanceOf(NotFoundException.class);
        assertThat(service.findByTask("u2", "t1").collectList().block()).isEmpty();
        assertThat(service.findByTask("u1", "t1").collectList().block()).hasSize(1);
        assertThat(service.findByBot("u1", null, 10, 0).collectList().block()).hasSize(1);
        assertThat(service.findByBot("u2", null, 10, 0).collectList().block()).isEmpty();
    }

    @Test
    void newVersionIncrementsVersionAndContent() {
        Artifact first = service.create(command("u1", "b1", "t1", "doc.md", "text/markdown", null,
                "v1".getBytes(StandardCharsets.UTF_8))).block();

        Artifact second = service.newVersion("u1", first.artifactId(),
                "v2".getBytes(StandardCharsets.UTF_8), Map.of("note", "second")).block();

        assertThat(second).isNotNull();
        assertThat(second.artifactId()).isEqualTo(first.artifactId());
        assertThat(second.version()).isEqualTo(2);
        assertThat(second.storageKey()).isNotEqualTo(first.storageKey());
        assertThat(second.createdAt()).isEqualTo(first.createdAt());
        assertThat(second.metadata()).containsEntry("note", "second");
        assertThat(new String(service.download("u1", first.artifactId()).block(),
                StandardCharsets.UTF_8)).isEqualTo("v2");
        assertThat(events.types).hasSize(2);
    }

    @Test
    void registersCreatedArtifactsAsL4Memories() throws InterruptedException {
        RecordingMemory memory = new RecordingMemory();
        service.setMemoryWriteService(TestProviders.provider(memory));

        Artifact artifact = service.create(command("u1", "b1", "t1", "report.md",
                "text/markdown", null, "body".getBytes(StandardCharsets.UTF_8))).block();
        long deadline = System.currentTimeMillis() + 2000;
        while (memory.commands.isEmpty() && System.currentTimeMillis() < deadline) {
            Thread.sleep(10);
        }

        assertThat(memory.commands).hasSize(1);
        MemoryWriteCommand command = memory.commands.get(0);
        assertThat(command.layer()).isEqualTo(MemoryLayer.ARTIFACT);
        assertThat(command.content()).contains(artifact.artifactId());
        assertThat(command.metadata()).containsEntry("artifactId", artifact.artifactId());
    }

    @Test
    void emptyContentIsAccepted() {
        Artifact artifact = service.create(command("u1", null, null, "empty.bin",
                "application/octet-stream", null, null)).block();

        assertThat(artifact).isNotNull();
        assertThat(artifact.sizeBytes()).isZero();
        assertThat(service.download("u1", artifact.artifactId()).block()).isEmpty();
    }

    private static ArtifactService.ArtifactCreateCommand command(String userId, String botId,
            String taskId, String name, String mimeType, ArtifactType type, byte[] content) {
        return new ArtifactService.ArtifactCreateCommand(userId, botId, taskId, null, name, mimeType,
                type, content, Map.of());
    }

    private static String sha256(byte[] content) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(content);
            StringBuilder builder = new StringBuilder();
            for (byte value : digest) {
                builder.append(Character.forDigit((value >> 4) & 0xF, 16));
                builder.append(Character.forDigit(value & 0xF, 16));
            }
            return builder.toString();
        } catch (Exception ex) {
            throw new IllegalStateException(ex);
        }
    }

    private static final class RecordingMemory implements MemoryWriteService {

        private final List<MemoryWriteCommand> commands = new ArrayList<>();

        @Override
        public Mono<AgentMemory> rememberAndReturn(MemoryWriteCommand command) {
            commands.add(command);
            return Mono.empty();
        }

        @Override
        public Mono<Void> remember(MemoryWriteCommand command) {
            commands.add(command);
            return Mono.empty();
        }

        @Override
        public Mono<List<AgentMemory>> recall(MemoryQuery query) {
            return Mono.just(List.of());
        }

        @Override
        public Mono<Void> forgetByScope(MemoryScope scope) {
            return Mono.empty();
        }

        @Override
        public Mono<String> renderContext(MemoryQuery query) {
            return Mono.just("");
        }
    }

    private static final class RecordingEvents implements PlatformEventService {

        private final List<PlatformEventType> types = new ArrayList<>();

        @Override
        public Mono<PlatformEvent> publish(PlatformEvent event) {
            types.add(event.eventType());
            return Mono.just(event);
        }

        @Override
        public Mono<PlatformEvent> emit(String userId, String botId, String taskId, String runId,
                String agentId, String parentAgentId, PlatformEventType type,
                Map<String, Object> payload) {
            types.add(type);
            return Mono.just(new PlatformEvent("evt_" + types.size(), types.size(), userId, botId,
                    taskId, runId, agentId, parentAgentId, type, payload, Instant.now()));
        }

        @Override
        public Flux<PlatformEvent> streamTask(String taskId, String lastEventId) {
            return Flux.empty();
        }

        @Override
        public Flux<PlatformEvent> streamUser(String userId, String lastEventId) {
            return Flux.empty();
        }
    }
}
