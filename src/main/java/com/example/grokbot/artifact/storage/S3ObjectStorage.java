package com.example.grokbot.artifact.storage;

import com.example.grokbot.common.error.InvalidRequestException;
import com.example.grokbot.common.error.NotFoundException;
import com.example.grokbot.infrastructure.config.AutoBotProperties;
import java.net.URI;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.CreateBucketRequest;
import software.amazon.awssdk.services.s3.model.GetObjectRequest;
import software.amazon.awssdk.services.s3.model.HeadBucketRequest;
import software.amazon.awssdk.services.s3.model.NoSuchKeyException;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;
import software.amazon.awssdk.services.s3.model.S3Exception;
import software.amazon.awssdk.core.sync.RequestBody;

/**
 * S3 compatible object storage adapter (AWS S3, KS3, MinIO) selected with
 * {@code grokbot.artifact.storage=s3}. The endpoint, region and static credentials come from
 * {@code grokbot.artifact.*}; the bucket is created on first use when possible (best effort, a
 * missing IAM permission is logged and does not break reads/writes).
 */
@Component
@ConditionalOnProperty(name = "grokbot.artifact.storage", havingValue = "s3")
public class S3ObjectStorage implements ObjectStorage {

    private static final Logger log = LoggerFactory.getLogger(S3ObjectStorage.class);

    private final AutoBotProperties properties;
    private final String bucket;
    private volatile S3Client client;

    public S3ObjectStorage(AutoBotProperties properties) {
        this.properties = properties;
        this.bucket = properties.getArtifact().getBucket();
    }

    @Override
    public String provider() {
        return "s3";
    }

    @Override
    public Mono<String> put(String key, byte[] content, String contentType) {
        return Mono.defer(() -> {
            validateKey(key);
            byte[] bytes = content == null ? new byte[0] : content;
            return blocking(() -> {
                ensureBucket();
                PutObjectRequest.Builder request = PutObjectRequest.builder().bucket(bucket).key(key);
                if (contentType != null && !contentType.isBlank()) {
                    request.contentType(contentType);
                }
                s3().putObject(request.build(), RequestBody.fromBytes(bytes));
                return key;
            });
        });
    }

    @Override
    public Mono<byte[]> get(String key) {
        return Mono.defer(() -> {
            validateKey(key);
            return blocking(() -> {
                try {
                    return s3().getObjectAsBytes(GetObjectRequest.builder().bucket(bucket).key(key).build())
                            .asByteArray();
                } catch (NoSuchKeyException ex) {
                    throw new NotFoundException("artifact object", key);
                }
            });
        });
    }

    @Override
    public Mono<Void> delete(String key) {
        return Mono.defer(() -> {
            validateKey(key);
            return blocking(() -> {
                s3().deleteObject(builder -> builder.bucket(bucket).key(key));
                return true;
            }).then();
        });
    }

    /** Lazily built client: context startup does not depend on network reachability. */
    private S3Client s3() {
        S3Client current = client;
        if (current != null) {
            return current;
        }
        synchronized (this) {
            if (client == null) {
                String region = properties.getArtifact().getRegion();
                software.amazon.awssdk.services.s3.S3ClientBuilder builder = S3Client.builder()
                        .region(Region.of(region == null || region.isBlank() ? "us-east-1" : region))
                        .forcePathStyle(true);
                String endpoint = properties.getArtifact().getEndpoint();
                if (endpoint != null && !endpoint.isBlank()) {
                    builder.endpointOverride(URI.create(endpoint.strip()));
                }
                String accessKey = properties.getArtifact().getAccessKey();
                String secretKey = properties.getArtifact().getSecretKey();
                if (accessKey != null && !accessKey.isBlank() && secretKey != null
                        && !secretKey.isBlank()) {
                    builder.credentialsProvider(StaticCredentialsProvider.create(
                            AwsBasicCredentials.create(accessKey, secretKey)));
                }
                client = builder.build();
            }
            return client;
        }
    }

    private void ensureBucket() {
        try {
            s3().headBucket(HeadBucketRequest.builder().bucket(bucket).build());
        } catch (S3Exception ex) {
            if (ex.statusCode() == 404) {
                try {
                    s3().createBucket(CreateBucketRequest.builder().bucket(bucket).build());
                    log.info("Created object storage bucket {}", bucket);
                } catch (RuntimeException createError) {
                    log.warn("Unable to create bucket {}: {}", bucket, createError.getMessage());
                }
            } else {
                log.warn("Unable to verify bucket {}: {}", bucket, ex.getMessage());
            }
        } catch (RuntimeException ex) {
            log.warn("Unable to verify bucket {}: {}", bucket, ex.getMessage());
        }
    }

    private static void validateKey(String key) {
        if (key == null || key.isBlank()) {
            throw new InvalidRequestException("object key is required");
        }
        if (key.length() > 1024 || key.indexOf('\0') >= 0) {
            throw new InvalidRequestException("invalid object key");
        }
    }

    private static <T> Mono<T> blocking(java.util.concurrent.Callable<T> action) {
        return Mono.fromCallable(action).subscribeOn(Schedulers.boundedElastic());
    }
}
