package com.example.grokbot.deliverable.conversion;

import java.util.List;
import reactor.core.publisher.Mono;

/** Converts an existing deliverable artifact into another local deliverable format. */
public interface ArtifactConversionService {

    Mono<ConversionTargets> targets(String userId, String artifactId);

    Mono<com.example.grokbot.deliverable.DeliverableResult> convert(String userId,
            String artifactId, String targetFormat, String title);

    record ConversionTargets(String sourceFormat, List<Target> targets) {
        public record Target(String format, String label) {
        }
    }
}
