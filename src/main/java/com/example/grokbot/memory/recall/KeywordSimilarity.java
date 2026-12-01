package com.example.grokbot.memory.recall;

import com.example.grokbot.common.util.Texts;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Deterministic lexical similarity used as the keyword/recency fallback when the vector index has
 * no entry for a memory (or when embeddings are disabled). It is a cosine over token sets.
 *
 * <p>Chinese/Japanese/Korean text is additionally split into single characters and character
 * bigrams: splitting on non-letter boundaries alone treats a whole Chinese sentence as one token
 * and makes recall effectively random for Chinese prompts.
 */
public final class KeywordSimilarity {

    private KeywordSimilarity() {
    }

    public static double score(String query, String content) {
        if (query == null || query.isBlank() || content == null || content.isBlank()) {
            return 0.0;
        }
        Set<String> left = tokens(query);
        Set<String> right = tokens(content);
        if (left.isEmpty() || right.isEmpty()) {
            return 0.0;
        }
        int intersection = 0;
        for (String token : left) {
            if (right.contains(token)) {
                intersection++;
            }
        }
        if (intersection == 0) {
            return 0.0;
        }
        return intersection / Math.sqrt((double) left.size() * right.size());
    }

    private static Set<String> tokens(String text) {
        return new LinkedHashSet<>(tokenize(text));
    }

    /** Token list cheaply exposed for debugging / tests. */
    public static List<String> tokenList(String text) {
        return tokenize(text);
    }

    private static List<String> tokenize(String text) {
        List<String> tokens = new ArrayList<>();
        if (text == null || text.isBlank()) {
            return tokens;
        }
        String normalized = text.toLowerCase(Locale.ROOT);
        StringBuilder latin = new StringBuilder();
        char previousCjk = 0;
        for (int i = 0; i < normalized.length(); i++) {
            char c = normalized.charAt(i);
            if (Texts.isCjk(c)) {
                flushLatin(latin, tokens);
                tokens.add(String.valueOf(c));
                if (previousCjk != 0) {
                    tokens.add(new String(new char[] {previousCjk, c}));
                }
                previousCjk = c;
            } else if (Character.isLetterOrDigit(c)) {
                previousCjk = 0;
                latin.append(c);
            } else {
                flushLatin(latin, tokens);
                previousCjk = 0;
            }
        }
        flushLatin(latin, tokens);
        return tokens;
    }

    private static void flushLatin(StringBuilder latin, List<String> tokens) {
        if (latin.length() >= 2) {
            tokens.add(latin.toString());
        }
        latin.setLength(0);
    }
}
