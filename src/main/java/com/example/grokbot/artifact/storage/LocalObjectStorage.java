package com.example.grokbot.artifact.storage;

import com.example.grokbot.common.error.InvalidRequestException;
import com.example.grokbot.common.error.NotFoundException;
import com.example.grokbot.infrastructure.config.AutoBotProperties;
import java.io.IOException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;

/**
 * Local filesystem object storage (default for development and tests).
 *
 * <p>Keys are validated (no absolute paths, no traversal), hashed with SHA-256 so the on-disk layout
 * never depends on user supplied characters, and written atomically: content goes to a temp file in
 * the storage root first and is then moved into place, so readers never observe partial objects.
 */
@Component
@ConditionalOnProperty(name = "grokbot.artifact.storage", havingValue = "local", matchIfMissing = true)
public class LocalObjectStorage implements ObjectStorage {

    private static final int MAX_KEY_LENGTH = 512;

    private final Path root;

    public LocalObjectStorage(AutoBotProperties properties) {
        String configured = properties.getArtifact().getLocalRoot();
        String value = configured == null || configured.isBlank()
                ? System.getProperty("java.io.tmpdir") + "/grokbot-artifacts" : configured;
        this.root = Path.of(value).toAbsolutePath().normalize();
    }

    @Override
    public String provider() {
        return "local";
    }

    @Override
    public Mono<String> put(String key, byte[] content, String contentType) {
        return Mono.defer(() -> {
            validateKey(key);
            byte[] bytes = content == null ? new byte[0] : content;
            return blocking(() -> {
                Path target = pathFor(key);
                Files.createDirectories(target.getParent());
                Path tmpDir = root.resolve(".tmp");
                Files.createDirectories(tmpDir);
                Path temp = Files.createTempFile(tmpDir, "object-", ".tmp");
                try {
                    Files.write(temp, bytes);
                    try {
                        Files.move(temp, target, StandardCopyOption.ATOMIC_MOVE,
                                StandardCopyOption.REPLACE_EXISTING);
                    } catch (AtomicMoveNotSupportedException ex) {
                        Files.move(temp, target, StandardCopyOption.REPLACE_EXISTING);
                    }
                } finally {
                    Files.deleteIfExists(temp);
                }
                return key;
            });
        });
    }

    @Override
    public Mono<byte[]> get(String key) {
        return Mono.defer(() -> {
            validateKey(key);
            return blocking(() -> {
                Path target = pathFor(key);
                if (!Files.isRegularFile(target)) {
                    throw new NotFoundException("artifact object", key);
                }
                return Files.readAllBytes(target);
            });
        });
    }

    @Override
    public Mono<Void> delete(String key) {
        return Mono.defer(() -> {
            validateKey(key);
            return blocking(() -> {
                Files.deleteIfExists(pathFor(key));
                return true;
            }).then();
        });
    }

    /** Resolve the on-disk path of a key (hashed to keep the layout path safe). */
    public Path pathFor(String key) {
        String hash = sha256Hex(key);
        return root.resolve(hash.substring(0, 2)).resolve(hash);
    }

    /** Root directory of the local object storage. */
    public Path root() {
        return root;
    }

    /** Reject keys that could escape the storage root. */
    public static void validateKey(String key) {
        if (key == null || key.isBlank()) {
            throw new InvalidRequestException("object key is required");
        }
        if (key.length() > MAX_KEY_LENGTH) {
            throw new InvalidRequestException("object key is too long");
        }
        if (key.indexOf('\0') >= 0 || key.indexOf('\\') >= 0) {
            throw new InvalidRequestException("object key contains illegal characters");
        }
        if (key.startsWith("/") || key.startsWith("~")) {
            throw new InvalidRequestException("object key must be relative");
        }
        for (String segment : key.split("/")) {
            if (segment.equals("..") || segment.equals(".")) {
                throw new InvalidRequestException("object key must not contain path traversal");
            }
        }
    }

    private static String sha256Hex(String value) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] bytes = digest.digest(value.getBytes(java.nio.charset.StandardCharsets.UTF_8));
            StringBuilder builder = new StringBuilder(bytes.length * 2);
            for (byte b : bytes) {
                builder.append(Character.forDigit((b >> 4) & 0xF, 16));
                builder.append(Character.forDigit(b & 0xF, 16));
            }
            return builder.toString();
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 is not available", ex);
        }
    }

    private static <T> Mono<T> blocking(java.util.concurrent.Callable<T> action) {
        return Mono.fromCallable(action).subscribeOn(Schedulers.boundedElastic());
    }
}
