package com.example.grokbot.share;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.example.grokbot.artifact.ArtifactService;
import com.example.grokbot.artifact.domain.Artifact;
import com.example.grokbot.artifact.storage.ObjectStorage;
import com.example.grokbot.common.enums.ArtifactType;
import com.example.grokbot.common.error.InvalidRequestException;
import com.example.grokbot.infrastructure.config.AutoBotProperties;
import com.example.grokbot.infrastructure.persistence.InMemoryDocumentStore;
import java.time.Clock;
import java.time.Instant;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import reactor.core.publisher.Mono;

class ArtifactShareServiceTest {

    private ArtifactService artifacts;
    private ObjectStorage storage;
    private AutoBotProperties properties;
    private ArtifactShareService service;
    private Artifact artifact;

    @BeforeEach
    void setUp() {
        artifacts = mock(ArtifactService.class);
        storage = mock(ObjectStorage.class);
        properties = new AutoBotProperties();
        properties.getArtifact().setPublicBaseUrl("http://example.test");
        service = new ArtifactShareService(new InMemoryDocumentStore(), artifacts, storage,
                properties, Clock.systemUTC());
        artifact = new Artifact("art1", "u1", "bot", "task", null, "report.html",
                "text/html", ArtifactType.DOCUMENT, 10, "key", 1, null, Map.of(),
                Instant.now(), Instant.now());
        when(artifacts.get("u1", "art1")).thenReturn(Mono.just(artifact));
        when(artifacts.download("u1", "art1")).thenReturn(Mono.just("<html>ok</html>".getBytes()));
    }

    @Test
    void createsLocalTokenUrlAndResolvesIt() {
        ArtifactShare share = service.share("u1", "art1", "local").block();

        assertThat(share).isNotNull();
        assertThat(share.mode()).isEqualTo("local");
        assertThat(share.url()).startsWith("http://example.test/share/");
        assertThat(service.find(share.token()).block()).isEqualTo(share);
    }

    @Test
    void s3RequiresStorageAndPublicBase() {
        when(storage.provider()).thenReturn("local");
        assertThatThrownBy(() -> service.share("u1", "art1", "s3").block())
                .isInstanceOf(InvalidRequestException.class)
                .hasMessageContaining("storage=s3");

        when(storage.provider()).thenReturn("s3");
        assertThatThrownBy(() -> service.share("u1", "art1", "s3").block())
                .isInstanceOf(InvalidRequestException.class)
                .hasMessageContaining("s3-public-base-url");
    }

    @Test
    void rejectsUnknownMode() {
        assertThatThrownBy(() -> service.share("u1", "art1", "ftp").block())
                .isInstanceOf(InvalidRequestException.class)
                .hasMessageContaining("share mode");
    }
}
