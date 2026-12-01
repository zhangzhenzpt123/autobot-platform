package com.example.grokbot.interfaces.http;

import com.example.grokbot.artifact.ArtifactService;
import com.example.grokbot.artifact.domain.Artifact;
import com.example.grokbot.common.enums.ArtifactType;
import com.example.grokbot.common.error.InvalidRequestException;
import com.example.grokbot.common.security.TenantContext;
import com.example.grokbot.common.util.PageResult;
import com.example.grokbot.interfaces.http.dto.CreateArtifactRequest;
import com.example.grokbot.interfaces.http.dto.UpdateArtifactContentRequest;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Mono;

/** Artifact API: create (base64), list, metadata and download. */
@RestController
@RequestMapping("/v1/artifacts")
public class ArtifactController {

    private final ArtifactService artifactService;

    public ArtifactController(ArtifactService artifactService) {
        this.artifactService = artifactService;
    }

    @PostMapping
    public Mono<Artifact> create(@RequestBody CreateArtifactRequest request) {
        if (request.base64Content() == null) {
            return Mono.error(new InvalidRequestException("base64Content is required"));
        }
        byte[] content;
        try {
            content = Base64.getDecoder().decode(request.base64Content());
        } catch (IllegalArgumentException ex) {
            return Mono.error(new InvalidRequestException("base64Content is not valid base64"));
        }
        ArtifactType type;
        try {
            type = request.type() == null ? ArtifactType.OTHER
                    : ArtifactType.valueOf(request.type().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException error) {
            return Mono.error(new InvalidRequestException("Unsupported artifact type: "
                    + request.type()));
        }
        return TenantContext.userId().flatMap(userId -> artifactService.create(
                new ArtifactService.ArtifactCreateCommand(userId, request.botId(), request.taskId(), null,
                        request.name() == null ? "artifact" : request.name(),
                        request.mimeType() == null ? "application/octet-stream" : request.mimeType(),
                        type, content, request.metadata())));
    }

    @GetMapping
    public Mono<PageResult<Artifact>> list(@RequestParam(required = false) String taskId,
            @RequestParam(required = false) String botId,
            @RequestParam(defaultValue = "50") int limit,
            @RequestParam(defaultValue = "0") int offset) {
        return TenantContext.userId().flatMapMany(userId -> {
            if (taskId != null) {
                return artifactService.findByTask(userId, taskId);
            }
            if (botId != null) {
                return artifactService.findByBot(userId, botId, limit, offset);
            }
            return artifactService.findByBot(userId, null, limit, offset);
        }).collectList().map(PageResult::of);
    }

    @GetMapping("/{artifactId}")
    public Mono<Artifact> get(@PathVariable String artifactId) {
        return TenantContext.userId().flatMap(userId -> artifactService.get(userId, artifactId));
    }

    @GetMapping("/{artifactId}/content")
    public Mono<ResponseEntity<byte[]>> download(@PathVariable String artifactId) {
        return TenantContext.userId()
                .flatMap(userId -> artifactService.get(userId, artifactId)
                        .flatMap(artifact -> artifactService.download(userId, artifactId)
                                .map(bytes -> ResponseEntity.ok()
                                        .contentType(mediaType(artifact.mimeType()))
                                        // Structured header building prevents CR/LF and quote
                                        // injection through user supplied artifact names.
                                        .header(HttpHeaders.CONTENT_DISPOSITION,
                                                ContentDisposition.attachment()
                                                        .filename(artifact.name(),
                                                                StandardCharsets.UTF_8)
                                                        .build().toString())
                                        .header("X-Content-Type-Options", "nosniff")
                                        .body(bytes))));
    }

    /** Edits a text deliverable (HTML/Markdown/draw.io/Excalidraw) as a newArtifact version. */
    @PutMapping("/{artifactId}")
    public Mono<Artifact> updateContent(@PathVariable String artifactId,
            @RequestBody UpdateArtifactContentRequest request) {
        if (request == null || request.content() == null) {
            return Mono.error(new InvalidRequestException("content is required"));
        }
        return TenantContext.userId()
                .flatMap(userId -> artifactService.get(userId, artifactId)
                        .flatMap(artifact -> {
                            if (!isTextMime(artifact.mimeType())) {
                                return Mono.error(new InvalidRequestException(
                                        "Only text artifacts can be edited in the console: "
                                                + artifact.mimeType()));
                            }
                            Map<String, Object> metadata = new LinkedHashMap<>();
                            metadata.put("editedAt", java.time.Instant.now().toString());
                            metadata.put("editedBy", "web-console");
                            if (request.note() != null && !request.note().isBlank()) {
                                metadata.put("note", request.note().strip());
                            }
                            return artifactService.newVersion(userId, artifactId,
                                    request.content().getBytes(StandardCharsets.UTF_8), metadata);
                        }));
    }

    private MediaType mediaType(String mimeType) {
        if (mimeType == null || mimeType.isBlank()) {
            return MediaType.APPLICATION_OCTET_STREAM;
        }
        try {
            return MediaType.parseMediaType(mimeType);
        } catch (RuntimeException error) {
            return MediaType.APPLICATION_OCTET_STREAM;
        }
    }

    private boolean isTextMime(String mimeType) {
        if (mimeType == null) {
            return false;
        }
        String mime = mimeType.toLowerCase(Locale.ROOT);
        return mime.startsWith("text/") || mime.contains("json") || mime.contains("xml")
                || mime.contains("yaml") || mime.contains("markdown")
                || mime.contains("jgraph") || mime.contains("drawio")
                || mime.contains("excalidraw") || mime.contains("mxfile");
    }

    @PostMapping("/{artifactId}/versions")
    public Mono<Artifact> newVersion(@PathVariable String artifactId,
            @RequestBody Map<String, Object> body) {
        String base64 = String.valueOf(body.getOrDefault("base64Content", ""));
        byte[] content;
        try {
            content = Base64.getDecoder().decode(base64);
        } catch (IllegalArgumentException ex) {
            return Mono.error(new InvalidRequestException("base64Content is not valid base64"));
        }
        return TenantContext.userId()
                .flatMap(userId -> artifactService.newVersion(userId, artifactId, content,
                        Map.of("note", String.valueOf(body.getOrDefault("note", "")))));
    }
}