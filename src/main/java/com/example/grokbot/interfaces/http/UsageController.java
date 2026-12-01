package com.example.grokbot.interfaces.http;

import com.example.grokbot.agent.domain.AgentRun;
import com.example.grokbot.agent.repository.AgentRunRepository;
import com.example.grokbot.common.security.TenantContext;
import com.example.grokbot.task.TaskService;
import com.example.grokbot.usage.TokenUsageRecorder;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Mono;

/**
 * Token accounting API.
 *
 * <p>{@code GET /v1/usage/summary} returns process-wide totals (per source and per model).
 * {@code GET /v1/tasks/{taskId}/usage} returns the task total plus a per-run breakdown, so the
 * console can explain "this deliverable cost N tokens, X% served from cache".
 *
 * <p>Totals come from the live {@link TokenUsageRecorder}; after a restart they are rebuilt from
 * the usage persisted on each {@link AgentRun}, so historical tasks still answer the question.
 */
@RestController
@RequestMapping("/v1")
public class UsageController {

    private final TokenUsageRecorder recorder;
    private final TaskService taskService;
    private final AgentRunRepository runRepository;

    public UsageController(TokenUsageRecorder recorder, TaskService taskService,
            AgentRunRepository runRepository) {
        this.recorder = recorder;
        this.taskService = taskService;
        this.runRepository = runRepository;
    }

    @GetMapping("/usage/summary")
    public Mono<Map<String, Object>> summary() {
        return Mono.just(recorder.summary());
    }

    /**
     * Tenant scoped, detailed consumption overview: totals, cache metrics, breakdowns by model,
     * source, bot, task and day, plus the most recent model calls.
     */
    @GetMapping("/usage/overview")
    public Mono<Map<String, Object>> overview(
            @RequestParam(defaultValue = "100") int limit) {
        return TenantContext.userId().map(userId -> recorder.userSummary(userId, limit));
    }

    @GetMapping({"/usage/tasks/{taskId}", "/tasks/{taskId}/usage"})
    public Mono<Map<String, Object>> taskUsage(@PathVariable String taskId) {
        return TenantContext.userId()
                .flatMap(userId -> taskService.get(userId, taskId))
                .flatMapMany(task -> runRepository.findByTask(taskId))
                .collectList()
                .map(runs -> taskPayload(taskId, runs));
    }

    private Map<String, Object> taskPayload(String taskId, List<AgentRun> runs) {
        long[] totals = new long[5];
        int calls = 0;
        List<Map<String, Object>> byRun = new ArrayList<>();
        for (AgentRun run : runs) {
            Map<String, Object> usage = run.usage() == null ? Map.of() : run.usage();
            Map<?, ?> tokens = usage.get("tokens") instanceof Map<?, ?> map ? map : Map.of();
            long prompt = number(tokens.get("promptTokens"), usage.get("promptTokens"));
            long completion = number(tokens.get("completionTokens"), usage.get("completionTokens"));
            long total = number(tokens.get("totalTokens"), usage.get("totalTokens"));
            long cached = number(tokens.get("cachedTokens"), usage.get("cachedTokens"));
            int modelCalls = (int) number(usage.get("modelCalls"));
            if (total > 0) {
                calls++;
                totals[0] += prompt;
                totals[1] += completion;
                totals[2] += total;
                totals[3] += cached;
                totals[4] += modelCalls;
            }
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("runId", run.runId());
            item.put("framework", run.framework());
            item.put("status", run.status() == null ? null : run.status().name());
            item.put("modelCalls", modelCalls);
            item.put("promptTokens", prompt);
            item.put("completionTokens", completion);
            item.put("totalTokens", total);
            item.put("cachedTokens", cached);
            item.put("cacheHitRate", rate(cached, prompt));
            item.values().removeIf(java.util.Objects::isNull);
            byRun.add(item);
        }

        Map<String, Object> live = recorder.taskSummary(taskId);
        long liveCalls = number(live.get("calls"));
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("taskId", taskId);
        if (liveCalls > 0) {
            payload.putAll(live);
            payload.put("source", "live");
        } else {
            payload.put("calls", calls);
            payload.put("promptTokens", totals[0]);
            payload.put("completionTokens", totals[1]);
            payload.put("totalTokens", totals[2]);
            payload.put("cachedTokens", totals[3]);
            payload.put("cacheMissTokens", Math.max(0, totals[0] - totals[3]));
            payload.put("cacheHitRate", rate(totals[3], totals[0]));
            payload.put("cacheHitPercent", Math.round(rate(totals[3], totals[0]) * 10000d) / 100d);
            payload.put("modelCalls", totals[4]);
            payload.put("source", "runs");
        }
        payload.put("runs", byRun);
        return payload;
    }

    private static long number(Object... candidates) {
        for (Object candidate : candidates) {
            if (candidate instanceof Number numberValue) {
                return Math.max(0, numberValue.longValue());
            }
        }
        return 0;
    }

    private static double rate(long cached, long prompt) {
        double value = prompt == 0 ? 0d : Math.min(1d, (double) cached / (double) prompt);
        return Math.round(value * 10000d) / 10000d;
    }
}
