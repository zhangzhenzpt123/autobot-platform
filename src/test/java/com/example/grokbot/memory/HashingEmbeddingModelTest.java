package com.example.grokbot.memory;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.example.grokbot.memory.embedding.HashingEmbeddingModel;
import org.junit.jupiter.api.Test;

class HashingEmbeddingModelTest {

    private final HashingEmbeddingModel model = new HashingEmbeddingModel(512);

    @Test
    void producesDeterministicNormalisedVectors() {
        float[] first = model.vector("the user prefers concise weekly reports");
        float[] second = model.vector("the user prefers concise weekly reports");
        assertEquals(512, first.length);
        for (int i = 0; i < first.length; i++) {
            assertEquals(first[i], second[i], 1e-9);
        }
        double norm = 0.0;
        for (float value : first) {
            norm += (double) value * value;
        }
        assertEquals(1.0, Math.sqrt(norm), 1e-5);
        assertEquals("hashing-512", model.modelId());
        assertEquals(512, model.dimensions());
    }

    @Test
    void differentTextsProduceDifferentVectors() {
        float[] left = model.vector("customer account health report");
        float[] right = model.vector("kubernetes cluster autoscaling");
        double similarity = cosine(left, right);
        assertTrue(similarity < 0.9, "unrelated texts should not be nearly identical: " + similarity);
        double selfSimilarity = cosine(left, model.vector("customer account health report"));
        assertEquals(1.0, selfSimilarity, 1e-5);
    }

    @Test
    void blankTextIsZeroVector() {
        float[] vector = model.vector("   ");
        assertEquals(512, vector.length);
        for (float value : vector) {
            assertEquals(0.0f, value);
        }
    }

    private static double cosine(float[] left, float[] right) {
        double dot = 0.0;
        for (int i = 0; i < left.length; i++) {
            dot += (double) left[i] * right[i];
        }
        return dot;
    }
}
