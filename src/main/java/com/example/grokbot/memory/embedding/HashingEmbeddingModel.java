package com.example.grokbot.memory.embedding;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import reactor.core.publisher.Mono;

/**
 * Deterministic offline embedding adapter: character n-gram hashing into a fixed dimension,
 * signed feature hashing and L2 normalisation. The output is stable across JVMs (it only uses
 * stable string hashes), which makes recall tests and demos reproducible without a model provider.
 */
public final class HashingEmbeddingModel implements EmbeddingModel {

    public static final int DEFAULT_DIMENSIONS = 512;
    private static final int DEFAULT_NGRAM = 3;

    private final int dimensions;
    private final String modelId;

    public HashingEmbeddingModel() {
        this(DEFAULT_DIMENSIONS);
    }

    public HashingEmbeddingModel(int dimensions) {
        this.dimensions = dimensions <= 0 ? DEFAULT_DIMENSIONS : dimensions;
        this.modelId = "hashing-" + this.dimensions;
    }

    @Override
    public Mono<float[]> embed(String text) {
        return Mono.fromCallable(() -> vector(text));
    }

    @Override
    public Mono<List<float[]>> embedAll(List<String> texts) {
        return Mono.fromCallable(() -> {
            List<float[]> vectors = new ArrayList<>();
            if (texts != null) {
                for (String text : texts) {
                    vectors.add(vector(text));
                }
            }
            return vectors;
        });
    }

    @Override
    public int dimensions() {
        return dimensions;
    }

    @Override
    public String modelId() {
        return modelId;
    }

    /** Synchronous deterministic embedding, exposed for tests and batch tooling. */
    public float[] vector(String text) {
        float[] vector = new float[dimensions];
        if (text == null || text.isBlank()) {
            return vector;
        }
        String normalized = text.toLowerCase(Locale.ROOT);
        List<String> tokens = tokenize(normalized);
        for (String token : tokens) {
            addFeature(vector, token, 1.0f);
            String padded = "$" + token + "$";
            for (int i = 0; i + DEFAULT_NGRAM <= padded.length(); i++) {
                addFeature(vector, padded.substring(i, i + DEFAULT_NGRAM), 0.5f);
            }
        }
        normalize(vector);
        return vector;
    }

    private void addFeature(float[] vector, String feature, float weight) {
        int hash = fnv1a(feature);
        int index = Math.floorMod(hash, dimensions);
        float sign = ((hash >>> 15) & 1) == 0 ? 1.0f : -1.0f;
        vector[index] += sign * weight;
    }

    private static List<String> tokenize(String text) {
        List<String> tokens = new ArrayList<>();
        StringBuilder current = new StringBuilder();
        char previousCjk = 0;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (com.example.grokbot.common.util.Texts.isCjk(c)) {
                if (!current.isEmpty()) {
                    tokens.add(current.toString());
                    current.setLength(0);
                }
                // Chinese/Japanese/Korean has no word delimiters: index the character and the
                // character bigram so lexical overlap actually works for Chinese prompts.
                tokens.add(String.valueOf(c));
                if (previousCjk != 0) {
                    tokens.add(new String(new char[] {previousCjk, c}));
                }
                previousCjk = c;
            } else if (Character.isLetterOrDigit(c)) {
                previousCjk = 0;
                current.append(c);
            } else {
                previousCjk = 0;
                if (!current.isEmpty()) {
                    tokens.add(current.toString());
                    current.setLength(0);
                }
            }
        }
        if (!current.isEmpty()) {
            tokens.add(current.toString());
        }
        return tokens;
    }

    private static int fnv1a(String value) {
        int hash = 0x811c9dc5;
        for (int i = 0; i < value.length(); i++) {
            hash ^= value.charAt(i);
            hash *= 0x01000193;
        }
        return hash;
    }

    private static void normalize(float[] vector) {
        double norm = 0.0;
        for (float value : vector) {
            norm += (double) value * value;
        }
        if (norm <= 0.0) {
            return;
        }
        double scale = 1.0 / Math.sqrt(norm);
        for (int i = 0; i < vector.length; i++) {
            vector[i] = (float) (vector[i] * scale);
        }
    }
}
