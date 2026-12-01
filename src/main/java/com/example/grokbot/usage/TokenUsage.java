package com.example.grokbot.usage;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

/**
 * Canonical, provider independent token accounting for one model call.
 *
 * <p>Different SDKs report usage with different names: DeepSeek returns
 * {@code prompt_tokens/completion_tokens/prompt_cache_hit_tokens}, Spring AI exposes
 * {@link org.springframework.ai.chat.metadata.Usage} with optional cache read/write counters, and
 * AgentScope reports {@code inputTokens/outputTokens/cachedTokens}. This record normalises all of
 * them into one payload so the {@code TOKEN_USAGE} event, run metadata and usage API always expose
 * the same fields:
 *
 * <ul>
 *   <li>{@code promptTokens} (input), {@code completionTokens} (output), {@code totalTokens}</li>
 *   <li>{@code cachedTokens} (cache hits), {@code cacheWriteTokens}, {@code cacheMissTokens}</li>
 *   <li>{@code cacheHitRate} (0..1) and {@code cacheHitPercent} (0..100) in the payload</li>
 * </ul>
 *
 * <p>{@code estimated} marks synthetic numbers produced by deterministic offline models so
 * consumers never mistake them for real billing data.
 */
public record TokenUsage(
        String provider,
        String model,
        String source,
        String userId,
        String botId,
        String taskId,
        String runId,
        String agentId,
        long promptTokens,
        long completionTokens,
        long totalTokens,
        long cachedTokens,
        long cacheWriteTokens,
        long reasoningTokens,
        double cacheHitRate,
        boolean estimated,
        Instant timestamp,
        Map<String, Object> extra) {

    public TokenUsage {
        promptTokens = Math.max(0, promptTokens);
        completionTokens = Math.max(0, completionTokens);
        totalTokens = totalTokens > 0 ? totalTokens : promptTokens + completionTokens;
        cachedTokens = Math.max(0, cachedTokens);
        cacheWriteTokens = Math.max(0, cacheWriteTokens);
        reasoningTokens = Math.max(0, reasoningTokens);
        cacheHitRate = promptTokens == 0
                ? 0d
                : Math.min(1d, (double) cachedTokens / (double) promptTokens);
        timestamp = timestamp == null ? Instant.now() : timestamp;
        extra = sanitize(extra == null ? Map.of() : extra);
    }

    /** Prompt side (input) token count. */
    public long inputTokens() {
        return promptTokens;
    }

    /** Completion side (output) token count. */
    public long outputTokens() {
        return completionTokens;
    }

    /** Tokens that were not served from cache. */
    public long cacheMissTokens() {
        return Math.max(0, promptTokens - cachedTokens);
    }

    /** Cache hit rate in percent, rounded to two decimals (0..100). */
    public double cacheHitPercent() {
        return Math.round(cacheHitRate * 10000d) / 100d;
    }

    /** Add another call, keeping scope of this usage and recomputing the cache hit rate. */
    public TokenUsage plus(TokenUsage other) {
        if (other == null) {
            return this;
        }
        long prompt = promptTokens + other.promptTokens;
        long cached = cachedTokens + other.cachedTokens;
        return new TokenUsage(
                firstNonBlank(provider, other.provider),
                firstNonBlank(model, other.model),
                firstNonBlank(source, other.source),
                firstNonBlank(userId, other.userId),
                firstNonBlank(botId, other.botId),
                firstNonBlank(taskId, other.taskId),
                firstNonBlank(runId, other.runId),
                firstNonBlank(agentId, other.agentId),
                prompt,
                completionTokens + other.completionTokens,
                totalTokens + other.totalTokens,
                cached,
                cacheWriteTokens + other.cacheWriteTokens,
                reasoningTokens + other.reasoningTokens,
                prompt == 0 ? 0d : Math.min(1d, (double) cached / (double) prompt),
                estimated || other.estimated,
                other.timestamp.isAfter(timestamp) ? other.timestamp : timestamp,
                extra);
    }

    public TokenUsage withEstimated(boolean value) {
        return new TokenUsage(provider, model, source, userId, botId, taskId, runId, agentId,
                promptTokens, completionTokens, totalTokens, cachedTokens, cacheWriteTokens,
                reasoningTokens, cacheHitRate, value, timestamp, extra);
    }

    public TokenUsage withScope(String userId, String botId, String taskId, String runId,
            String agentId) {
        return new TokenUsage(provider, model, source, userId, botId, taskId, runId, agentId,
                promptTokens, completionTokens, totalTokens, cachedTokens, cacheWriteTokens,
                reasoningTokens, cacheHitRate, estimated, timestamp, extra);
    }

    /** Event payload / API shape. Null scope fields are omitted (events reject null values). */
    public Map<String, Object> toPayload() {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("provider", provider);
        payload.put("model", model);
        payload.put("source", source);
        payload.put("userId", userId);
        payload.put("botId", botId);
        payload.put("taskId", taskId);
        payload.put("runId", runId);
        payload.put("agentId", agentId);
        payload.put("inputTokens", promptTokens);
        payload.put("outputTokens", completionTokens);
        payload.put("promptTokens", promptTokens);
        payload.put("completionTokens", completionTokens);
        payload.put("totalTokens", totalTokens);
        payload.put("cachedTokens", cachedTokens);
        payload.put("cacheHitTokens", cachedTokens);
        payload.put("cacheMissTokens", cacheMissTokens());
        payload.put("cacheWriteTokens", cacheWriteTokens);
        payload.put("reasoningTokens", reasoningTokens);
        payload.put("cacheHitRate", round(cacheHitRate, 4));
        payload.put("cacheHitPercent", cacheHitPercent());
        payload.put("estimated", estimated);
        payload.put("timestamp", timestamp == null ? null : timestamp.toString());
        payload.putAll(extra);
        payload.values().removeIf(Objects::isNull);
        return payload;
    }

    // ------------------------------------------------------------------
    // Provider normalisation
    // ------------------------------------------------------------------

    /** Normalise a generic usage map (OpenAI/DeepSeek style snake_case or camelCase). */
    public static TokenUsage fromMap(Map<String, Object> raw, String provider, String model,
            String source, String userId, String botId, String taskId, String runId,
            String agentId) {
        Map<String, Object> usage = raw == null ? Map.of() : raw;
        long prompt = number(usage, "promptTokens", "prompt_tokens", "inputTokens", "input_tokens",
                "input");
        long completion = number(usage, "completionTokens", "completion_tokens", "outputTokens",
                "output_tokens", "output");
        long total = number(usage, "totalTokens", "total_tokens", "total");
        long cached = number(usage, "cacheHitTokens", "cache_hit_tokens", "cachedTokens",
                "cached_tokens", "prompt_cache_hit_tokens", "cacheReadInputTokens",
                "cache_read_input_tokens", "cache_tokens");
        if (cached == 0) {
            cached = nested(usage, "prompt_tokens_details", "cached_tokens");
        }
        if (cached == 0) {
            cached = nested(usage, "promptTokensDetails", "cachedTokens");
        }
        long cacheWrite = number(usage, "cacheWriteTokens", "cache_creation_input_tokens",
                "cache_creation_tokens", "cacheWriteInputTokens", "cache_write_input_tokens");
        long reasoning = number(usage, "reasoningTokens", "reasoning_tokens");
        if (reasoning == 0) {
            reasoning = nested(usage, "completion_tokens_details", "reasoning_tokens");
        }
        return new TokenUsage(provider, model, source, userId, botId, taskId, runId, agentId,
                prompt, completion, total, cached, cacheWrite, reasoning,
                prompt == 0 ? 0d : Math.min(1d, (double) cached / (double) prompt),
                booleanValue(usage.get("estimated")), Instant.now(), Map.of());
    }

    /** Normalise Spring AI {@link org.springframework.ai.chat.metadata.Usage}. */
    public static TokenUsage fromSpringAi(org.springframework.ai.chat.metadata.Usage usage,
            String provider, String model, String source, String userId, String botId,
            String taskId, String runId, String agentId) {
        if (usage == null) {
            return null;
        }
        long prompt = longValue(usage.getPromptTokens());
        long completion = longValue(usage.getCompletionTokens());
        long total = longValue(usage.getTotalTokens());
        long cached = Math.max(0, longValue(usage.getCacheReadInputTokens()));
        long cacheWrite = Math.max(0, longValue(usage.getCacheWriteInputTokens()));
        if (cached == 0) {
            cached = nativeCachedTokens(usage.getNativeUsage());
        }
        long reasoning = nativeReasoningTokens(usage.getNativeUsage());
        if (total <= 0) {
            total = prompt + completion;
        }
        return new TokenUsage(provider, model, source, userId, botId, taskId, runId, agentId,
                prompt, completion, total, cached, cacheWrite, reasoning,
                prompt == 0 ? 0d : Math.min(1d, (double) cached / (double) prompt),
                model != null && model.toLowerCase(java.util.Locale.ROOT).startsWith("deterministic"),
                Instant.now(), Map.of());
    }

    /** Normalise AgentScope {@code io.agentscope.core.model.ChatUsage}. */
    public static TokenUsage fromAgentScope(io.agentscope.core.model.ChatUsage usage,
            String provider, String model, String source, String userId, String botId,
            String taskId, String runId, String agentId) {
        if (usage == null) {
            return null;
        }
        long prompt = Math.max(0, usage.getInputTokens());
        long completion = Math.max(0, usage.getOutputTokens());
        long total = usage.getTotalTokens() > 0 ? usage.getTotalTokens() : prompt + completion;
        long cached = Math.max(0, usage.getCachedTokens());
        return new TokenUsage(provider, model, source, userId, botId, taskId, runId, agentId,
                prompt, completion, total, cached, Math.max(0, usage.getCacheCreationTokens()),
                Math.max(0, usage.getReasoningTokens()),
                prompt == 0 ? 0d : Math.min(1d, (double) cached / (double) prompt),
                model != null && model.toLowerCase(java.util.Locale.ROOT).startsWith("deterministic"),
                Instant.now(), Map.of());
    }

    /** Sum of a stream of usages, used by runtimes and the dispatch loop. */
    public static TokenUsage aggregate(Iterable<TokenUsage> usages) {
        TokenUsage total = null;
        for (TokenUsage usage : usages) {
            if (usage == null) {
                continue;
            }
            total = total == null ? usage : total.plus(usage);
        }
        return total;
    }

    // ------------------------------------------------------------------
    // Value helpers
    // ------------------------------------------------------------------

    private static long number(Map<String, Object> map, String... keys) {
        for (String key : keys) {
            Object value = map.get(key);
            long parsed = longValue(value);
            if (parsed > 0) {
                return parsed;
            }
        }
        return 0;
    }

    private static long nested(Map<String, Object> map, String parent, String child) {
        Object value = map.get(parent);
        if (value instanceof Map<?, ?> nested) {
            return longValue(nested.get(child));
        }
        return 0;
    }

    private static long longValue(Object value) {
        if (value instanceof Number number) {
            return Math.max(0, number.longValue());
        }
        if (value instanceof String text && !text.isBlank()) {
            try {
                return Math.max(0, (long) Double.parseDouble(text.trim()));
            } catch (NumberFormatException ignored) {
                return 0;
            }
        }
        return 0;
    }

    private static boolean booleanValue(Object value) {
        if (value instanceof Boolean bool) {
            return bool;
        }
        return value != null && "true".equalsIgnoreCase(String.valueOf(value));
    }

    /**
     * Reads cache hit tokens from a provider native usage object (DeepSeek exposes
     * {@code promptTokensDetails.cachedTokens}) without a compile-time provider dependency.
     */
    private static long nativeCachedTokens(Object nativeUsage) {
        Object details = invoke(nativeUsage, "promptTokensDetails");
        return Math.max(longValue(invoke(details, "cachedTokens")),
                longValue(invoke(details, "cached_tokens")));
    }

    private static long nativeReasoningTokens(Object nativeUsage) {
        Object details = invoke(nativeUsage, "completionTokensDetails");
        return Math.max(longValue(invoke(details, "reasoningTokens")),
                longValue(invoke(details, "reasoning_tokens")));
    }

    private static Object invoke(Object target, String method) {
        if (target == null) {
            return null;
        }
        try {
            return target.getClass().getMethod(method).invoke(target);
        } catch (ReflectiveOperationException | RuntimeException ignored) {
            return null;
        }
    }

    private static Map<String, Object> sanitize(Map<String, Object> map) {
        Map<String, Object> clean = new LinkedHashMap<>();
        map.forEach((key, value) -> {
            if (key != null && value != null) {
                clean.put(key, value);
            }
        });
        return Map.copyOf(clean);
    }

    private static String firstNonBlank(String left, String right) {
        return left != null && !left.isBlank() ? left : right;
    }

    private static double round(double value, int scale) {
        double factor = Math.pow(10, scale);
        return Math.round(value * factor) / factor;
    }
}
