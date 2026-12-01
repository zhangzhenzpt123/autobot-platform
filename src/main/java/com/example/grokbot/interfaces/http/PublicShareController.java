package com.example.grokbot.interfaces.http;

import com.example.grokbot.artifact.ArtifactService;
import com.example.grokbot.artifact.domain.Artifact;
import com.example.grokbot.common.error.NotFoundException;
import com.example.grokbot.share.ArtifactShare;
import com.example.grokbot.share.ArtifactShareService;
import java.nio.charset.StandardCharsets;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Mono;

/** Public, tokenized artifact URLs (no tenant header required). */
@RestController
public class PublicShareController {

    private final ArtifactShareService shares;
    private final ArtifactService artifacts;

    public PublicShareController(ArtifactShareService shares, ArtifactService artifacts) {
        this.shares = shares;
        this.artifacts = artifacts;
    }

    @GetMapping("/share/{token}")
    public Mono<ResponseEntity<byte[]>> content(@PathVariable String token) {
        return shares.find(token)
                .switchIfEmpty(Mono.error(new NotFoundException("share", token)))
                .flatMap(share -> artifacts.get(share.userId(), share.artifactId())
                        .flatMap(artifact -> artifacts.download(share.userId(),
                                        share.artifactId())
                                .map(bytes -> response(artifact, bytes))));
    }

    private static ResponseEntity<byte[]> response(Artifact artifact, byte[] bytes) {
        MediaType type;
        try {
            type = MediaType.parseMediaType(artifact.mimeType() == null
                    ? MediaType.APPLICATION_OCTET_STREAM_VALUE : artifact.mimeType());
        } catch (RuntimeException error) {
            type = MediaType.APPLICATION_OCTET_STREAM;
        }
        return ResponseEntity.ok()
                .contentType(type)
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.inline()
                        .filename(artifact.name(), StandardCharsets.UTF_8)
                        .build().toString())
                .header("X-Content-Type-Options", "nosniff")
                .header("Content-Security-Policy", "sandbox")
                .body(bytes);
    }
}
