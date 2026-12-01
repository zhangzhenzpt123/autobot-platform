package com.example.grokbot.memory.recall;

import com.example.grokbot.memory.config.MemoryProperties;
import com.example.grokbot.memory.domain.AgentMemory;
import com.example.grokbot.memory.domain.MemoryLifecycle;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;

/**
 * Rank memories by {@code importance * w1 + similarity * w2 + recency * w3}. Recency decays with a
 * configurable half life, similarity comes from the vector index (or the lexical fallback), and
 * ties are broken deterministically by memory id.
 */
public final class MemoryRanker {

    public record Weights(double importanceWeight, double similarityWeight, double recencyWeight,
            double recencyHalfLifeHours) {

        public static Weights from(MemoryProperties.Ranking ranking) {
            if (ranking == null) {
                return new Weights(0.5, 0.35, 0.15, 72);
            }
            return new Weights(ranking.getImportanceWeight(), ranking.getSimilarityWeight(),
                    ranking.getRecencyWeight(), ranking.getRecencyHalfLifeHours());
        }
    }

    public record Scored(AgentMemory memory, double similarity, double score) {
    }

    public List<Scored> rank(List<AgentMemory> memories, Map<String, Double> similarities, Instant now,
            Weights weights, int limit) {
        if (memories == null || memories.isEmpty()) {
            return List.of();
        }
        Instant reference = now == null ? Instant.now() : now;
        Weights effective = weights == null ? new Weights(0.5, 0.35, 0.15, 72) : weights;
        List<Scored> ranked = new ArrayList<>();
        for (AgentMemory memory : memories) {
            if (memory == null) {
                continue;
            }
            double similarity = similarityFor(memory, similarities);
            double recency = recency(memory, reference, effective.recencyHalfLifeHours());
            // Frequently reused memories are more likely to matter again; the boost is bounded so
            // it can never outrank a large importance/similarity gap.
            double access = Math.min(1.0,
                    Math.log1p(Math.max(0, memory.accessCount())) / Math.log1p(25.0));
            // Confidence scales importance: an unconfirmed auto-extracted fact should not outrank
            // an explicitly confirmed preference. Pinned memories get a small explicit boost.
            double confidence = MemoryLifecycle.confidence(memory, 1.0);
            double confidenceFactor = 0.5 + 0.5 * confidence;
            double pinnedBoost = MemoryLifecycle.isPinned(memory) ? 0.08 : 0.0;
            double score = effective.importanceWeight() * clamp01(memory.importance())
                    * confidenceFactor
                    + effective.similarityWeight() * clamp01(similarity)
                    + effective.recencyWeight() * recency
                    + 0.05 * access
                    + pinnedBoost;
            ranked.add(new Scored(memory, similarity, score));
        }
        ranked.sort(Comparator.comparingDouble(Scored::score).reversed()
                .thenComparing(scored -> scored.memory().importance(), Comparator.reverseOrder())
                .thenComparing(scored -> scored.memory().memoryId()));
        int effectiveLimit = limit <= 0 ? ranked.size() : Math.min(limit, ranked.size());
        return List.copyOf(ranked.subList(0, effectiveLimit));
    }

    private static double similarityFor(AgentMemory memory, Map<String, Double> similarities) {
        if (similarities == null || memory.memoryId() == null) {
            return 0.0;
        }
        Double value = similarities.get(memory.memoryId());
        return value == null ? 0.0 : value;
    }

    static double recency(AgentMemory memory, Instant now, double halfLifeHours) {
        Instant timestamp = memory.updatedAt() != null ? memory.updatedAt() : memory.createdAt();
        if (timestamp == null) {
            return 0.5;
        }
        double hours = Math.max(0.0, Duration.between(timestamp, now).toMillis() / 3_600_000.0);
        double halfLife = halfLifeHours <= 0 ? 72 : halfLifeHours;
        return Math.pow(0.5, hours / halfLife);
    }

    private static double clamp01(double value) {
        if (Double.isNaN(value)) {
            return 0.0;
        }
        return Math.max(0.0, Math.min(1.0, value));
    }
}
