package com.example.grokbot.interfaces.http;

import com.example.grokbot.artifact.ai.AiEditRun;
import com.example.grokbot.artifact.ai.ArtifactAiEditService;
import com.example.grokbot.common.security.TenantContext;
import com.example.grokbot.interfaces.http.dto.CreateAiEditRequest;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Mono;

/**
 * AI conversation-driven artifact editing: submit an instruction, poll the run, and receive the same
 * artifact id at a new version. The artifact URL stays stable for previews/downloads.
 */
@RestController
@RequestMapping("/v1/artifacts/{artifactId}/ai-edits")
public class ArtifactAiEditController {

    private final ArtifactAiEditService service;

    public ArtifactAiEditController(ArtifactAiEditService service) {
        this.service = service;
    }

    @PostMapping
    public Mono<AiEditRun> start(@PathVariable String artifactId,
            @RequestBody CreateAiEditRequest request) {
        return TenantContext.userId().flatMap(userId ->
                service.start(userId, artifactId, request == null ? null : request.instruction()));
    }

    @GetMapping("/{editId}")
    public Mono<AiEditRun> get(@PathVariable String artifactId, @PathVariable String editId) {
        return TenantContext.userId().flatMap(userId ->
                service.get(userId, artifactId, editId));
    }
}
