package com.example.grokbot.common.enums;

import com.example.grokbot.common.error.InvalidRequestException;
import java.util.Locale;

/**
 * Reasoning strength requested for a model call.
 *
 * <p>Exposed as an optional {@code reasoningEffort} field on task and chat requests. When omitted
 * the platform default ({@code grokbot.llm.reasoning-effort}, {@code high}) is used.
 *
 * <p>DeepSeek currently accepts {@code high} and {@code max} only, so {@code minimal}/{@code low}/
 * {@code medium} are normalised to {@code high} on the wire for the DeepSeek provider. Other
 * OpenAI compatible providers receive the requested level unchanged.
 */
public enum ReasoningEffort {
    MINIMAL,
    LOW,
    MEDIUM,
    HIGH,
    MAX;

    /** Platform default when a request does not specify an effort. */
    public static final ReasoningEffort DEFAULT = HIGH;

    public String id() {
        return name().toLowerCase(Locale.ROOT);
    }

    /** Strict parse used by HTTP entry points; unknown values become a 400. */
    public static ReasoningEffort parse(String raw) {
        if (raw == null || raw.isBlank()) {
            return DEFAULT;
        }
        String value = raw.trim().toLowerCase(Locale.ROOT);
        return switch (value) {
            case "minimal" -> MINIMAL;
            case "low" -> LOW;
            case "medium", "med" -> MEDIUM;
            case "high", "height", "heigth", "default" -> HIGH;
            case "max", "maximum", "xhigh" -> MAX;
            default -> throw new InvalidRequestException("Unsupported reasoningEffort: " + raw
                    + " (supported: minimal, low, medium, high, max)");
        };
    }

    /** Lenient parse used from runtime metadata: invalid values fall back to the default. */
    public static ReasoningEffort from(String raw) {
        try {
            return parse(raw);
        } catch (InvalidRequestException error) {
            return DEFAULT;
        }
    }

    /**
     * Provider wire value. DeepSeek only understands {@code high}/{@code max}; everything below
     * {@code max} is sent as {@code high} so a request never fails because of the level name.
     */
    public String wire(String provider) {
        String normalized = provider == null ? "" : provider.trim().toLowerCase(Locale.ROOT);
        if ("deepseek".equals(normalized)) {
            return this == MAX ? "max" : "high";
        }
        return id();
    }
}
