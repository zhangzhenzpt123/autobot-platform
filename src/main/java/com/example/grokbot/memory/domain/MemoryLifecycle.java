package com.example.grokbot.memory.domain;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/**
 * Lifecycle metadata of a memory item. The durable schema is kept stable on purpose: lifecycle
 * fields live in {@code metadata} instead of adding record components, so existing documents and
 * adapters keep working while confidence, validity windows, pinning and dedupe hashes become
 * first class recall inputs.
 */
public final class MemoryLifecycle {

    public static final String CONFIDENCE = "confidence";
    public static final String VALID_FROM = "validFrom";
    public static final String VALID_UNTIL = "validUntil";
    public static final String LAST_CONFIRMED_AT = "lastConfirmedAt";
    public static final String PINNED = "pinned";
    public static final String CONTENT_HASH = "contentHash";

    private MemoryLifecycle() {
    }

    /**
     * Fills defaults before a memory is persisted: confidence, validity window, last confirmation
     * timestamp, pin flag and the normalized content hash used for dedupe/merge.
     */
    public static Map<String, Object> normalize(Map<String, Object> metadata, double importance,
            String source, String content, Instant now) {
        Instant timestamp = now == null ? Instant.now() : now;
        Map<String, Object> result = new LinkedHashMap<>();
        if (metadata != null) {
            result.putAll(metadata);
        }
        result.putIfAbsent(CONFIDENCE, defaultConfidence(importance));
        if (!result.containsKey(VALID_FROM)) {
            result.put(VALID_FROM, timestamp.toString());
        }
        result.put(LAST_CONFIRMED_AT, timestamp.toString());
        result.putIfAbsent(PINNED, Boolean.FALSE);
        if (source != null && !source.isBlank()) {
            result.put("source", source);
        }
        result.put(CONTENT_HASH, contentHash(content));
        return result;
    }

    /** Merges the metadata of a duplicate write into the already stored memory. */
    public static Map<String, Object> mergeMetadata(Map<String, Object> existing,
            Map<String, Object> incoming, Instant now) {
        Map<String, Object> result = new LinkedHashMap<>();
        if (existing != null) {
            result.putAll(existing);
        }
        if (incoming != null) {
            result.putAll(incoming);
        }
        double confidence = Math.max(confidence(existing, 0.0), confidence(incoming, 0.0));
        result.put(CONFIDENCE, confidence);
        result.put(LAST_CONFIRMED_AT, (now == null ? Instant.now() : now).toString());
        if (!result.containsKey(VALID_FROM)) {
            result.put(VALID_FROM, (now == null ? Instant.now() : now).toString());
        }
        // Re-confirming a fact without an explicit expiry revives it: the old validUntil must not
        // keep an actively confirmed memory invisible forever.
        if (incoming == null || !incoming.containsKey(VALID_UNTIL)) {
            result.remove(VALID_UNTIL);
        }
        if (!result.containsKey(PINNED)) {
            result.put(PINNED, Boolean.FALSE);
        }
        return result;
    }

    public static boolean isExpired(AgentMemory memory, Instant now) {
        Instant validUntil = instantValue(memory == null ? null
                : memory.metadata().get(VALID_UNTIL));
        return validUntil != null && !validUntil.isAfter(now == null ? Instant.now() : now);
    }

    public static boolean isEffective(AgentMemory memory, Instant now) {
        Instant validFrom = instantValue(memory == null ? null
                : memory.metadata().get(VALID_FROM));
        return validFrom == null || !validFrom.isAfter(now == null ? Instant.now() : now);
    }

    public static boolean isPinned(AgentMemory memory) {
        return memory != null && truthy(memory.metadata().get(PINNED));
    }

    public static double confidence(AgentMemory memory, double fallback) {
        return memory == null ? fallback : confidence(memory.metadata(), fallback);
    }

    public static double confidence(Map<String, Object> metadata, double fallback) {
        if (metadata == null) {
            return fallback;
        }
        Object value = metadata.get(CONFIDENCE);
        if (value instanceof Number number) {
            return clamp01(number.doubleValue());
        }
        if (value != null) {
            try {
                return clamp01(Double.parseDouble(String.valueOf(value)));
            } catch (NumberFormatException ignored) {
                return fallback;
            }
        }
        return fallback;
    }

    public static Instant instantValue(Object value) {
        if (value == null) {
            return null;
        }
        if (value instanceof Instant instant) {
            return instant;
        }
        if (value instanceof Number number) {
            return Instant.ofEpochMilli(number.longValue());
        }
        try {
            return Instant.parse(String.valueOf(value));
        } catch (RuntimeException ignored) {
            return null;
        }
    }

    /** Stable SHA-256 of the whitespace-normalized content, used for exact dedupe/merge. */
    public static String contentHash(String content) {
        String normalized = content == null ? "" : content.strip();
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest(normalized.getBytes(StandardCharsets.UTF_8));
            StringBuilder builder = new StringBuilder(hash.length * 2);
            for (byte value : hash) {
                builder.append(String.format(Locale.ROOT, "%02x", value));
            }
            return builder.toString();
        } catch (Exception error) {
            return Integer.toHexString(normalized.hashCode());
        }
    }

    private static double defaultConfidence(double importance) {
        return clamp01(Math.max(0.3, importance));
    }

    private static boolean truthy(Object value) {
        if (value == null) {
            return false;
        }
        if (value instanceof Boolean bool) {
            return bool;
        }
        if (value instanceof Number number) {
            return number.doubleValue() != 0;
        }
        String text = String.valueOf(value).strip().toLowerCase(Locale.ROOT);
        return "true".equals(text) || "1".equals(text) || "yes".equals(text);
    }

    private static double clamp01(double value) {
        if (Double.isNaN(value)) {
            return 0.0;
        }
        return Math.max(0.0, Math.min(1.0, value));
    }
}
