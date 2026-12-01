package com.example.grokbot.memory.recall;

import java.util.ArrayList;
import java.util.List;

/**
 * Maximal Marginal Relevance selection over ranked memories. Pure top-K recall often returns ten
 * paraphrases of the same fact, which wastes the prompt budget and hides complementary memories.
 * MMR balances the ranker score against similarity to already selected items, and additionally
 * drops near-duplicates above a configurable threshold.
 */
public final class MemoryDiversity {

    private MemoryDiversity() {
    }

    public static List<MemoryRanker.Scored> select(List<MemoryRanker.Scored> ranked, int limit,
            double lambda, double duplicateThreshold) {
        if (ranked == null || ranked.isEmpty()) {
            return List.of();
        }
        int effectiveLimit = limit <= 0 ? ranked.size() : Math.min(limit, ranked.size());
        double balance = Double.isNaN(lambda) ? 0.75 : Math.max(0.0, Math.min(1.0, lambda));
        double threshold = Double.isNaN(duplicateThreshold) ? 0.85
                : Math.max(0.5, Math.min(1.0, duplicateThreshold));
        List<MemoryRanker.Scored> remaining = new ArrayList<>(ranked);
        List<MemoryRanker.Scored> selected = new ArrayList<>();
        while (selected.size() < effectiveLimit && !remaining.isEmpty()) {
            MemoryRanker.Scored best = null;
            double bestScore = Double.NEGATIVE_INFINITY;
            for (MemoryRanker.Scored candidate : remaining) {
                double maxSimilarity = maxSimilarity(candidate, selected);
                if (maxSimilarity >= threshold) {
                    // Near duplicate of an already selected memory: skip entirely.
                    continue;
                }
                double score = balance * candidate.score()
                        - (1.0 - balance) * maxSimilarity;
                if (score > bestScore) {
                    bestScore = score;
                    best = candidate;
                }
            }
            if (best == null) {
                break;
            }
            selected.add(best);
            remaining.remove(best);
        }
        return List.copyOf(selected);
    }

    private static double maxSimilarity(MemoryRanker.Scored candidate,
            List<MemoryRanker.Scored> selected) {
        double max = 0.0;
        for (MemoryRanker.Scored item : selected) {
            double similarity = KeywordSimilarity.score(content(candidate),
                    content(item));
            if (similarity > max) {
                max = similarity;
            }
        }
        return max;
    }

    private static String content(MemoryRanker.Scored scored) {
        return scored == null || scored.memory() == null ? "" : scored.memory().content();
    }
}
