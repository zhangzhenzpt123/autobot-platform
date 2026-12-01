package com.example.grokbot.memory.embedding;

import java.util.List;
import reactor.core.publisher.Mono;

/** Embedding port: deterministic hashing adapter for offline runs, Spring AI adapter for real models. */
public interface EmbeddingModel {

    Mono<float[]> embed(String text);

    Mono<List<float[]>> embedAll(List<String> texts);

    int dimensions();

    String modelId();
}
