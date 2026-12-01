package com.example.grokbot.interfaces.http;

import com.example.grokbot.common.security.TenantContext;
import com.example.grokbot.deliverable.DeliverableResult;
import com.example.grokbot.deliverable.conversion.ArtifactConversionService;
import com.example.grokbot.interfaces.http.dto.ConvertArtifactRequest;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Mono;

/** Local deliverable-to-deliverable conversion API (Markdown mind map, Mermaid, HTML Open Design). */
@RestController
@RequestMapping("/v1/artifacts/{artifactId}/conversions")
public class ArtifactConversionController {

    private final ArtifactConversionService service;

    public ArtifactConversionController(ArtifactConversionService service) {
        this.service = service;
    }

    @GetMapping
    public Mono<ArtifactConversionService.ConversionTargets> targets(@PathVariable String artifactId) {
        return TenantContext.userId().flatMap(userId -> service.targets(userId, artifactId));
    }

    @PostMapping
    public Mono<DeliverableResult> convert(@PathVariable String artifactId,
            @RequestBody ConvertArtifactRequest request) {
        return TenantContext.userId().flatMap(userId -> service.convert(userId, artifactId,
                request == null ? null : request.targetFormat(),
                request == null ? null : request.title()));
    }
}
