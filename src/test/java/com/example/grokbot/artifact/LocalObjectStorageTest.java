package com.example.grokbot.artifact;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.example.grokbot.artifact.storage.LocalObjectStorage;
import com.example.grokbot.common.error.InvalidRequestException;
import com.example.grokbot.common.error.NotFoundException;
import com.example.grokbot.infrastructure.config.AutoBotProperties;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class LocalObjectStorageTest {

    @TempDir
    Path tempDir;

    private LocalObjectStorage storage;

    @BeforeEach
    void setUp() {
        AutoBotProperties properties = new AutoBotProperties();
        properties.getArtifact().setLocalRoot(tempDir.resolve("objects").toString());
        storage = new LocalObjectStorage(properties);
    }

    @Test
    void putWritesAtomicallyAndGetReturnsBytes() {
        byte[] content = "artifact body".getBytes(StandardCharsets.UTF_8);

        String key = storage.put("artifacts/u1/a/v1/report.md", content, "text/markdown").block();

        assertThat(key).isEqualTo("artifacts/u1/a/v1/report.md");
        assertThat(storage.get(key).block()).isEqualTo(content);
        Path stored = storage.pathFor(key);
        assertThat(Files.isRegularFile(stored)).isTrue();
        assertThat(stored.startsWith(storage.root())).isTrue();
    }

    @Test
    void overwriteReplacesContent() {
        String key = staticKey();
        storage.put(key, "first".getBytes(StandardCharsets.UTF_8), "text/plain").block();
        storage.put(key, "second".getBytes(StandardCharsets.UTF_8), "text/plain").block();

        assertThat(new String(storage.get(key).block(), StandardCharsets.UTF_8)).isEqualTo("second");
    }

    @Test
    void deleteRemovesObject() {
        String key = storage.put("artifacts/u1/x/v1/file.txt",
                "x".getBytes(StandardCharsets.UTF_8), "text/plain").block();

        storage.delete(key).block();

        assertThatThrownBy(() -> storage.get(key).block()).isInstanceOf(NotFoundException.class);
    }

    @Test
    void missingObjectRaisesNotFound() {
        assertThatThrownBy(() -> storage.get("artifacts/none/v1/none.txt").block())
                .isInstanceOf(NotFoundException.class);
    }

    @Test
    void unsafeKeysAreRejected() {
        assertThatThrownBy(() -> storage.put("../escape.txt", new byte[0], "text/plain").block())
                .isInstanceOf(InvalidRequestException.class);
        assertThatThrownBy(() -> storage.put("/absolute/path.txt", new byte[0], "text/plain").block())
                .isInstanceOf(InvalidRequestException.class);
        assertThatThrownBy(() -> storage.put("a/../../b.txt", new byte[0], "text/plain").block())
                .isInstanceOf(InvalidRequestException.class);
        assertThatThrownBy(() -> storage.get("").block())
                .isInstanceOf(InvalidRequestException.class);
    }

    @Test
    void storagePathIsSha256Hashed() {
        String key = "artifacts/u1/x/v1/file.txt";
        Path stored = storage.pathFor(key);

        assertThat(stored.getFileName().toString()).hasSize(64);
        assertThat(stored.getFileName().toString()).containsPattern("[0-9a-f]{64}");
        assertThat(storage.root().relativize(stored).getNameCount()).isEqualTo(2);
    }

    private static String staticKey() {
        return "artifacts/u1/static/v1/file.txt";
    }
}
