package com.example.grokbot.artifact.storage;

import reactor.core.publisher.Mono;

/** Object storage port: local filesystem for dev, KS3/S3 compatible adapter in production. */
public interface ObjectStorage {

    Mono<String> put(String key, byte[] content, String contentType);

    Mono<byte[]> get(String key);

    Mono<Void> delete(String key);

    String provider();
}
