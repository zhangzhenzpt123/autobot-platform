package com.example.grokbot.memory.embedding;

import com.example.grokbot.memory.config.MemoryProperties;
import java.util.ArrayList;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;

/**
 * Embedding adapter backed by a Spring AI {@code org.springframework.ai.embedding.EmbeddingModel}
 * bean. It is only wired when {@code grokbot.memory.embedding.provider=spring-ai} and a model bean
 * is present; otherwise the deterministic {@link HashingEmbeddingModel} stays active. Every call
 * runs on the bounded elastic scheduler because model clients perform blocking IO.
 */
public final class SpringAiEmbeddingAdapter implements EmbeddingModel {

    private static final Logger log = LoggerFactory.getLogger(SpringAiEmbeddingAdapter.class);

    private final ObjectProvider<org.springframework.ai.embedding.EmbeddingModel> models;
    private final String configuredModelId;
    private final int fallbackDimensions;
    private volatile Integer resolvedDimensions;

    public SpringAiEmbeddingAdapter(ObjectProvider<org.springframework.ai.embedding.EmbeddingModel> models,
            MemoryProperties.Embedding config) {
        this.models = models;
        this.configuredModelId = config == null || config.getModelId() == null || config.getModelId().isBlank()
                ? "spring-ai" : config.getModelId();
        this.fallbackDimensions = config == null || config.getDimensions() <= 0
                ? HashingEmbeddingModel.DEFAULT_DIMENSIONS : config.getDimensions();
    }

    @Override
    public Mono<float[]> embed(String text) {
        return Mono.fromCallable(() -> normalize(delegate().embed(text)))
                .subscribeOn(Schedulers.boundedElastic());
    }

    @Override
    public Mono<List<float[]>> embedAll(List<String> texts) {
        return Mono.fromCallable(() -> {
            List<float[]> vectors = new ArrayList<>();
            if (texts == null || texts.isEmpty()) {
                return vectors;
            }
            for (float[] vector : delegate().embed(texts)) {
                vectors.add(normalize(vector));
            }
            return vectors;
        }).subscribeOn(Schedulers.boundedElastic());
    }

    @Override
    public int dimensions() {
        Integer resolved = resolvedDimensions;
        if (resolved != null) {
            return resolved;
        }
        try {
            resolved = delegate().dimensions();
        } catch (RuntimeException error) {
            log.warn("Unable to resolve Spring AI embedding dimensions, using {}: {}", fallbackDimensions,
                    error.toString());
            resolved = fallbackDimensions;
        }
        resolvedDimensions = resolved;
        return resolved;
    }

    @Override
    public String modelId() {
        return configuredModelId;
    }

    private org.springframework.ai.embedding.EmbeddingModel delegate() {
        return models.orderedStream()
                .findFirst()
                .orElseThrow(() -> new IllegalStateException(
                        "No Spring AI EmbeddingModel bean available for the memory embedding adapter"));
    }

    private static float[] normalize(float[] vector) {
        if (vector == null) {
            return new float[0];
        }
        double norm = 0.0;
        for (float value : vector) {
            norm += (double) value * value;
        }
        if (norm <= 0.0) {
            return vector;
        }
        double scale = 1.0 / Math.sqrt(norm);
        float[] normalized = new float[vector.length];
        for (int i = 0; i < vector.length; i++) {
            normalized[i] = (float) (vector[i] * scale);
        }
        return normalized;
    }
}
