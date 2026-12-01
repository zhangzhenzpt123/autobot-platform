package com.example.grokbot.usage;

import com.example.grokbot.common.enums.PlatformEventType;
import com.example.grokbot.event.PlatformEventService;
import java.time.Instant;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedDeque;
import java.util.concurrent.atomic.AtomicReference;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

/**
 * Central sink for token accounting.
 *
 * <p>Every model call (agent runtime or internal gateway) reports one {@link TokenUsage}. The
 * recorder emits a {@code TOKEN_USAGE} platform event with the complete numbers and keeps rolling
 * totals per task, source and model so the usage API can answer "where did the tokens go?"
 * without scanning the event log.
 *
 * <p>Event publishing is best effort: a broken event bus must never fail a model call.
 */
@Component
public class TokenUsageRecorder {

    private static final Logger log = LoggerFactory.getLogger(TokenUsageRecorder.class);

    private static final int RECENT_PER_USER = 300;
    private static final ZoneId ZONE = ZoneId.systemDefault();

    private final ObjectProvider<PlatformEventService> events;
    private final ConcurrentHashMap<String, Totals> byTask = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, Totals> bySource = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, Totals> byModel = new ConcurrentHashMap<>();
    private final AtomicReference<Totals> total = new AtomicReference<>(Totals.empty());
    private final ConcurrentHashMap<String, Totals> byUser = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, ConcurrentHashMap<String, Totals>> byUserSource =
            new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, ConcurrentHashMap<String, Totals>> byUserModel =
            new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, ConcurrentHashMap<String, Totals>> byUserBot =
            new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, ConcurrentHashMap<String, Totals>> byUserTask =
            new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, ConcurrentHashMap<String, Totals>> byUserDay =
            new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, ConcurrentHashMap<String, String>> taskBotsByUser =
            new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, Deque<UsageCall>> recentByUser = new ConcurrentHashMap<>();

    public TokenUsageRecorder(ObjectProvider<PlatformEventService> events) {
        this.events = events;
    }

    /** Aggregate only, without publishing an event (used when the dispatcher already emits). */
    public void aggregateOnly(TokenUsage usage) {
        if (usage == null) {
            return;
        }
        total.updateAndGet(current -> current.plus(usage));
        if (notBlank(usage.taskId())) {
            byTask.compute(usage.taskId(), (key, current) ->
                    (current == null ? Totals.empty() : current).plus(usage));
        }
        bySource.compute(sourceKey(usage), (key, current) ->
                (current == null ? Totals.empty() : current).plus(usage));
        byModel.compute(modelKey(usage), (key, current) ->
                (current == null ? Totals.empty() : current).plus(usage));

        String user = userKey(usage);
        byUser.compute(user, (key, current) ->
                (current == null ? Totals.empty() : current).plus(usage));
        addNested(byUserSource, user, sourceKey(usage), usage);
        addNested(byUserModel, user, modelKey(usage), usage);
        addNested(byUserBot, user, botKey(usage), usage);
        if (notBlank(usage.taskId())) {
            addNested(byUserTask, user, usage.taskId(), usage);
            if (notBlank(usage.botId())) {
                taskBotsByUser.computeIfAbsent(user, key -> new ConcurrentHashMap<>())
                        .putIfAbsent(usage.taskId(), usage.botId());
            }
        }
        addNested(byUserDay, user, dayKey(usage.timestamp()), usage);
        remember(user, usage);
    }

    private static void addNested(
            ConcurrentHashMap<String, ConcurrentHashMap<String, Totals>> target,
            String user, String key, TokenUsage usage) {
        target.computeIfAbsent(user, ignored -> new ConcurrentHashMap<>())
                .compute(key, (ignored, current) ->
                        (current == null ? Totals.empty() : current).plus(usage));
    }

    private void remember(String user, TokenUsage usage) {
        Deque<UsageCall> recent = recentByUser.computeIfAbsent(user,
                ignored -> new ConcurrentLinkedDeque<>());
        recent.addFirst(UsageCall.of(usage));
        while (recent.size() > RECENT_PER_USER) {
            recent.pollLast();
        }
    }

    private static String userKey(TokenUsage usage) {
        return notBlank(usage.userId()) ? usage.userId() : "unknown";
    }

    private static String botKey(TokenUsage usage) {
        return notBlank(usage.botId()) ? usage.botId() : "system";
    }

    private static String dayKey(Instant timestamp) {
        Instant instant = timestamp == null ? Instant.now() : timestamp;
        return instant.atZone(ZONE).toLocalDate().toString();
    }

    /** Record usage and publish a {@code TOKEN_USAGE} event with the full payload. */
    public void record(TokenUsage usage) {
        if (usage == null) {
            return;
        }
        aggregateOnly(usage);
        PlatformEventService service = events.getIfAvailable();
        if (service == null) {
            return;
        }
        try {
            service.emit(usage.userId(), usage.botId(), usage.taskId(), usage.runId(),
                            usage.agentId(), null, PlatformEventType.TOKEN_USAGE,
                            usage.toPayload())
                    .doOnError(error -> log.debug("Unable to publish TOKEN_USAGE: {}",
                            error.toString()))
                    .onErrorResume(error -> reactor.core.publisher.Mono.empty())
                    .subscribe();
        } catch (RuntimeException error) {
            log.debug("Unable to publish TOKEN_USAGE: {}", error.toString());
        }
    }

    /** Process wide totals, per source and per model. */
    public Map<String, Object> summary() {
        Map<String, Object> payload = new LinkedHashMap<>(total.get().toPayload());
        payload.put("bySource", snapshot(bySource));
        payload.put("byModel", snapshot(byModel));
        return payload;
    }

    /** Live totals for one task (agent runs are additionally persisted on the run itself). */
    public Map<String, Object> taskSummary(String taskId) {
        Totals totals = taskId == null ? null : byTask.get(taskId);
        Map<String, Object> payload = new LinkedHashMap<>(
                totals == null ? Totals.empty().toPayload() : totals.toPayload());
        payload.put("taskId", taskId);
        return payload;
    }

    /** Tenant scoped overview: totals plus model/source/bot/task/day breakdowns and recent calls. */
    public Map<String, Object> userSummary(String userId) {
        return userSummary(userId, 100);
    }

    public Map<String, Object> userSummary(String userId, int recentLimit) {
        String user = notBlank(userId) ? userId : "unknown";
        Totals totals = byUser.getOrDefault(user, Totals.empty());
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("userId", userId == null ? "" : userId);
        payload.putAll(totals.toPayload());
        payload.put("realCalls", Math.max(0, totals.calls() - totals.estimatedCalls()));
        payload.put("estimatedPercent", percent(totals.estimatedCalls(), totals.calls()));
        payload.put("avgTokensPerCall", average(totals.totalTokens(), totals.calls()));
        payload.put("avgPromptTokensPerCall", average(totals.promptTokens(), totals.calls()));
        payload.put("avgCompletionTokensPerCall", average(totals.completionTokens(), totals.calls()));
        payload.put("cacheSavingsTokens", totals.cachedTokens());
        payload.put("bySource", groupList(byUserSource.get(user)));
        payload.put("byModel", modelList(byUserModel.get(user)));
        payload.put("byBot", groupList(byUserBot.get(user)));
        payload.put("byTask", taskList(user));
        payload.put("byDay", dayList(byUserDay.get(user)));
        payload.put("recent", recentList(user, Math.max(1, Math.min(recentLimit, 500))));
        payload.put("generatedAt", Instant.now().toString());
        return payload;
    }

    private static List<Map<String, Object>> groupList(
            Map<String, Totals> values) {
        List<Map<String, Object>> items = new ArrayList<>();
        if (values == null) {
            return items;
        }
        values.entrySet().stream()
                .sorted(Map.Entry.<String, Totals>comparingByValue(
                        Comparator.comparingLong(Totals::totalTokens)).reversed())
                .forEach(entry -> {
                    Map<String, Object> item = new LinkedHashMap<>();
                    item.put("key", entry.getKey());
                    item.putAll(entry.getValue().toPayload());
                    items.add(item);
                });
        return items;
    }

    private static List<Map<String, Object>> modelList(Map<String, Totals> values) {
        List<Map<String, Object>> items = new ArrayList<>();
        if (values == null) {
            return items;
        }
        values.entrySet().stream()
                .sorted(Map.Entry.<String, Totals>comparingByValue(
                        Comparator.comparingLong(Totals::totalTokens)).reversed())
                .forEach(entry -> {
                    String key = entry.getKey();
                    Map<String, Object> item = new LinkedHashMap<>();
                    item.put("key", key);
                    int slash = key.indexOf('/');
                    if (slash > 0) {
                        item.put("provider", key.substring(0, slash));
                        item.put("model", key.substring(slash + 1));
                    } else {
                        item.put("model", key);
                    }
                    item.putAll(entry.getValue().toPayload());
                    items.add(item);
                });
        return items;
    }

    private List<Map<String, Object>> taskList(String user) {
        List<Map<String, Object>> items = new ArrayList<>();
        Map<String, Totals> values = byUserTask.get(user);
        if (values == null) {
            return items;
        }
        Map<String, String> bots = taskBotsByUser.getOrDefault(user, new ConcurrentHashMap<>());
        values.entrySet().stream()
                .sorted(Map.Entry.<String, Totals>comparingByValue(
                        Comparator.comparingLong(Totals::totalTokens)).reversed())
                .forEach(entry -> {
                    Map<String, Object> item = new LinkedHashMap<>();
                    item.put("key", entry.getKey());
                    item.put("taskId", entry.getKey());
                    String bot = bots.get(entry.getKey());
                    if (notBlank(bot)) {
                        item.put("botId", bot);
                    }
                    item.putAll(entry.getValue().toPayload());
                    items.add(item);
                });
        return items;
    }

    private static List<Map<String, Object>> dayList(Map<String, Totals> values) {
        List<Map<String, Object>> items = new ArrayList<>();
        if (values == null) {
            return items;
        }
        values.entrySet().stream()
                .sorted(Map.Entry.comparingByKey())
                .forEach(entry -> {
                    Map<String, Object> item = new LinkedHashMap<>();
                    item.put("key", entry.getKey());
                    item.put("date", entry.getKey());
                    item.putAll(entry.getValue().toPayload());
                    items.add(item);
                });
        return items;
    }

    private List<Map<String, Object>> recentList(String user, int limit) {
        Deque<UsageCall> recent = recentByUser.get(user);
        if (recent == null || recent.isEmpty()) {
            return List.of();
        }
        List<UsageCall> calls = new ArrayList<>(recent);
        calls.sort(Comparator.comparing(UsageCall::timestamp,
                Comparator.nullsLast(Comparator.naturalOrder())).reversed());
        return calls.stream().limit(limit).map(UsageCall::toPayload).toList();
    }

    private static double average(long value, long calls) {
        return calls <= 0 ? 0d : round((double) value / (double) calls, 1);
    }

    private static double percent(long part, long whole) {
        return whole <= 0 ? 0d : round((double) part * 100d / (double) whole, 2);
    }

    private static double round(double value, int scale) {
        double factor = Math.pow(10, scale);
        return Math.round(value * factor) / factor;
    }

    /** Totals for one task, or {@code null} when nothing was recorded since start up. */
    public Totals totalsForTask(String taskId) {
        return taskId == null ? null : byTask.get(taskId);
    }

    /** Clears all aggregates (tests / manual reset). */
    public void reset() {
        total.set(Totals.empty());
        byTask.clear();
        bySource.clear();
        byModel.clear();
        byUser.clear();
        byUserSource.clear();
        byUserModel.clear();
        byUserBot.clear();
        byUserTask.clear();
        byUserDay.clear();
        taskBotsByUser.clear();
        recentByUser.clear();
    }

    private static Map<String, Object> snapshot(ConcurrentHashMap<String, Totals> values) {
        Map<String, Object> result = new LinkedHashMap<>();
        values.entrySet().stream()
                .sorted(Map.Entry.comparingByKey())
                .forEach(entry -> result.put(entry.getKey(), entry.getValue().toPayload()));
        return result;
    }

    private static String sourceKey(TokenUsage usage) {
        return notBlank(usage.source()) ? usage.source() : "unknown";
    }

    private static String modelKey(TokenUsage usage) {
        String model = notBlank(usage.model()) ? usage.model() : "unknown";
        return notBlank(usage.provider()) ? usage.provider() + "/" + model : model;
    }

    private static boolean notBlank(String value) {
        return value != null && !value.isBlank();
    }

    /** One recent model call, kept per user for the console's detailed usage table. */
    public record UsageCall(
            Instant timestamp,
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
            boolean estimated) {

        public static UsageCall of(TokenUsage usage) {
            return new UsageCall(
                    usage.timestamp() == null ? Instant.now() : usage.timestamp(),
                    usage.provider(), usage.model(), usage.source(), usage.userId(),
                    usage.botId(), usage.taskId(), usage.runId(), usage.agentId(),
                    usage.promptTokens(), usage.completionTokens(), usage.totalTokens(),
                    usage.cachedTokens(), usage.cacheWriteTokens(), usage.reasoningTokens(),
                    usage.estimated());
        }

        public Map<String, Object> toPayload() {
            double rate = promptTokens == 0 ? 0d
                    : Math.min(1d, (double) cachedTokens / (double) promptTokens);
            Map<String, Object> payload = new LinkedHashMap<>();
            payload.put("timestamp", timestamp == null ? null : timestamp.toString());
            payload.put("provider", provider);
            payload.put("model", model);
            payload.put("source", source);
            payload.put("userId", userId);
            payload.put("botId", botId);
            payload.put("taskId", taskId);
            payload.put("runId", runId);
            payload.put("agentId", agentId);
            payload.put("promptTokens", promptTokens);
            payload.put("inputTokens", promptTokens);
            payload.put("completionTokens", completionTokens);
            payload.put("outputTokens", completionTokens);
            payload.put("totalTokens", totalTokens);
            payload.put("cachedTokens", cachedTokens);
            payload.put("cacheHitTokens", cachedTokens);
            payload.put("cacheMissTokens", Math.max(0, promptTokens - cachedTokens));
            payload.put("cacheWriteTokens", cacheWriteTokens);
            payload.put("reasoningTokens", reasoningTokens);
            payload.put("cacheHitRate", round(rate, 4));
            payload.put("cacheHitPercent", round(rate * 100d, 2));
            payload.put("estimated", estimated);
            payload.values().removeIf(java.util.Objects::isNull);
            return payload;
        }
    }

    /** Immutable rolling totals with the same field names as a single call payload. */
    public record Totals(
            long calls,
            long promptTokens,
            long completionTokens,
            long totalTokens,
            long cachedTokens,
            long cacheWriteTokens,
            long reasoningTokens,
            long estimatedCalls) {

        public static Totals empty() {
            return new Totals(0, 0, 0, 0, 0, 0, 0, 0);
        }

        public Totals plus(TokenUsage usage) {
            if (usage == null) {
                return this;
            }
            return new Totals(
                    calls + 1,
                    promptTokens + usage.promptTokens(),
                    completionTokens + usage.completionTokens(),
                    totalTokens + usage.totalTokens(),
                    cachedTokens + usage.cachedTokens(),
                    cacheWriteTokens + usage.cacheWriteTokens(),
                    reasoningTokens + usage.reasoningTokens(),
                    estimatedCalls + (usage.estimated() ? 1 : 0));
        }

        public double cacheHitRate() {
            return promptTokens == 0 ? 0d : Math.min(1d, (double) cachedTokens / promptTokens);
        }

        public long cacheMissTokens() {
            return Math.max(0, promptTokens - cachedTokens);
        }

        public Map<String, Object> toPayload() {
            Map<String, Object> payload = new LinkedHashMap<>();
            payload.put("calls", calls);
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
            payload.put("cacheHitRate", Math.round(cacheHitRate() * 10000d) / 10000d);
            payload.put("cacheHitPercent", Math.round(cacheHitRate() * 10000d) / 100d);
            payload.put("estimatedCalls", estimatedCalls);
            return payload;
        }
    }
}
