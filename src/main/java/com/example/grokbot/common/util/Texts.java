package com.example.grokbot.common.util;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

/** Small text helpers shared across modules (compression, token-ish budgeting, slugs). */
public final class Texts {

    private Texts() {
    }

    public static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }

    public static String truncate(String value, int maxChars) {
        if (value == null) {
            return "";
        }
        if (value.length() <= maxChars) {
            return value;
        }
        return value.substring(0, Math.max(0, maxChars - 3)) + "...";
    }

    /**
     * Approximate prompt token count used by the context budget. Latin text is estimated at four
     * characters per token; CJK characters are counted as one token each (a conservative estimate
     * for Chinese/Japanese/Korean prompts).
     */
    public static int estimateTokens(String value) {
        if (value == null || value.isEmpty()) {
            return 0;
        }
        int cjk = 0;
        int other = 0;
        for (int i = 0; i < value.length(); i++) {
            if (isCjk(value.charAt(i))) {
                cjk++;
            } else {
                other++;
            }
        }
        return Math.max(1, cjk + (other + 3) / 4);
    }

    /** True for CJK code points that are usually tokenised one character at a time. */
    public static boolean isCjk(char value) {
        Character.UnicodeScript script = Character.UnicodeScript.of(value);
        return script == Character.UnicodeScript.HAN
                || script == Character.UnicodeScript.HIRAGANA
                || script == Character.UnicodeScript.KATAKANA
                || script == Character.UnicodeScript.HANGUL;
    }

    /**
     * Truncates a text while keeping both the head and the tail. Conclusions, constraints and
     * closing instructions usually live at the end, so head-only truncation loses the most
     * important part of an artifact or tool result.
     */
    public static String headTail(String value, int headChars, int tailChars) {
        if (value == null) {
            return "";
        }
        int head = Math.max(0, headChars);
        int tail = Math.max(0, tailChars);
        if (value.length() <= head + tail + 32) {
            return value;
        }
        int omitted = value.length() - head - tail;
        return value.substring(0, head).stripTrailing()
                + "\n...（省略 " + omitted + " 字符）...\n"
                + value.substring(value.length() - tail).stripLeading();
    }

    /** Head + tail truncation expressed in estimated tokens. */
    public static String truncateToTokens(String value, int maxTokens) {
        if (value == null || value.isEmpty()) {
            return "";
        }
        int budget = Math.max(16, maxTokens);
        int tokens = estimateTokens(value);
        if (tokens <= budget) {
            return value;
        }
        int targetChars = (int) Math.floor((double) value.length() * budget / tokens);
        targetChars = Math.max(24, Math.min(value.length(), targetChars));
        int tail = Math.max(8, targetChars / 4);
        int head = Math.max(16, targetChars - tail);
        return headTail(value, head, tail);
    }

    /** Token-budgeted single-line compression used by prompt sections. */
    public static String oneLine(String value, int maxTokens) {
        if (value == null) {
            return "";
        }
        return truncateToTokens(value.replaceAll("\\s+", " ").strip(), maxTokens);
    }

    /** Trim a list of memory snippets to a character budget, keeping the highest ranked first. */
    public static List<String> compressToBudget(List<String> snippets, int charBudget) {
        List<String> result = new ArrayList<>();
        int used = 0;
        for (String snippet : snippets) {
            if (snippet == null || snippet.isBlank()) {
                continue;
            }
            if (used + snippet.length() > charBudget) {
                break;
            }
            result.add(snippet);
            used += snippet.length();
        }
        return result;
    }

    public static String slug(String value) {
        if (value == null) {
            return "unnamed";
        }
        String slug = value.toLowerCase(Locale.ROOT).trim().replaceAll("[^a-z0-9\\u4e00-\\u9fa5]+", "-");
        slug = slug.replaceAll("^-+|-+$", "");
        return slug.isBlank() ? "unnamed" : slug;
    }

    public static List<String> splitLines(String value) {
        if (value == null || value.isBlank()) {
            return List.of();
        }
        return Arrays.stream(value.split("\\R")).map(String::trim).filter(s -> !s.isEmpty()).toList();
    }
}
