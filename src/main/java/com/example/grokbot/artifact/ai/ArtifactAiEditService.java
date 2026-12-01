package com.example.grokbot.artifact.ai;

import reactor.core.publisher.Mono;

/** Application service: edit an existing artifact through an AI instruction while keeping its id. */
public interface ArtifactAiEditService {

    Mono<AiEditRun> start(String userId, String artifactId, String instruction);

    Mono<AiEditRun> get(String userId, String artifactId, String editId);
}
