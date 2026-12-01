package com.example.grokbot.usage;

import static org.assertj.core.api.Assertions.assertThat;

import com.example.grokbot.common.enums.PlatformEventType;
import com.example.grokbot.event.PlatformEventService;
import com.example.grokbot.event.domain.PlatformEvent;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

class TokenUsageRecorderTest {

    @Test
    void emitsTokenUsageEventsAndAggregates() {
        CapturingEvents events = new CapturingEvents();
        TokenUsageRecorder recorder = new TokenUsageRecorder(provider(events));

        recorder.record(TokenUsage.fromMap(Map.of("prompt_tokens", 100, "completion_tokens", 20,
                        "cached_tokens", 80), "deepseek", "deepseek-chat", "agent:agentscope",
                "u1", "b1", "t1", "r1", "a1"));
        recorder.record(TokenUsage.fromMap(Map.of("prompt_tokens", 200, "completion_tokens", 40,
                        "cached_tokens", 10), "spring-ai", "deepseek-chat", "gateway:ensemble",
                "u1", "b1", "t1", "r2", "a2"));

        assertThat(events.events).hasSize(2);
        PlatformEvent first = events.events.get(0);
        assertThat(first.eventType()).isEqualTo(PlatformEventType.TOKEN_USAGE);
        assertThat(first.taskId()).isEqualTo("t1");
        assertThat(first.payload())
                .containsEntry("promptTokens", 100L)
                .containsEntry("completionTokens", 20L)
                .containsEntry("cachedTokens", 80L)
                .containsEntry("cacheHitPercent", 80.0)
                .containsEntry("source", "agent:agentscope");

        Map<String, Object> summary = recorder.summary();
        assertThat(summary).containsEntry("calls", 2L)
                .containsEntry("promptTokens", 300L)
                .containsEntry("completionTokens", 60L)
                .containsEntry("totalTokens", 360L)
                .containsEntry("cachedTokens", 90L);
        assertThat(summary.get("bySource")).isInstanceOf(Map.class);
        @SuppressWarnings("unchecked")
        Map<String, Object> bySource = (Map<String, Object>) summary.get("bySource");
        assertThat(bySource).containsKeys("agent:agentscope", "gateway:ensemble");

        assertThat(recorder.taskSummary("t1")).containsEntry("calls", 2L);
        assertThat(recorder.taskSummary("missing")).containsEntry("calls", 0L);
    }

    @Test
    void buildsTenantScopedOverviewWithBreakdownsAndRecentCalls() {
        TokenUsageRecorder recorder = new TokenUsageRecorder(provider(new CapturingEvents()));
        Instant dayOne = Instant.parse("2026-01-01T10:00:00Z");
        Instant dayTwo = Instant.parse("2026-01-02T10:00:00Z");
        recorder.aggregateOnly(usage("u1", "b1", "t1", "deepseek", "deepseek-chat",
                "agent:agentscope", 100, 20, 80, dayOne));
        recorder.aggregateOnly(usage("u1", "b1", "t1", "spring-ai", "deepseek-flash",
                "gateway:ensemble", 200, 40, 10, dayOne));
        recorder.aggregateOnly(usage("u1", "b2", "t2", "deepseek", "deepseek-chat",
                "agent:agentscope", 50, 5, 0, dayTwo));
        recorder.aggregateOnly(usage("u2", "b9", "t9", "deepseek", "deepseek-chat",
                "agent:agentscope", 900, 100, 0, dayTwo));

        Map<String, Object> overview = recorder.userSummary("u1", 10);
        assertThat(overview)
                .containsEntry("userId", "u1")
                .containsEntry("calls", 3L)
                .containsEntry("promptTokens", 350L)
                .containsEntry("completionTokens", 65L)
                .containsEntry("totalTokens", 415L)
                .containsEntry("cachedTokens", 90L)
                .containsEntry("cacheMissTokens", 260L)
                .containsEntry("realCalls", 3L);
        assertThat((List<?>) overview.get("bySource")).hasSize(2);
        assertThat((List<?>) overview.get("byModel")).hasSize(2);
        assertThat((List<?>) overview.get("byBot")).hasSize(2);
        assertThat((List<?>) overview.get("byTask")).hasSize(2);
        assertThat((List<?>) overview.get("byDay")).hasSize(2);
        assertThat((List<?>) overview.get("recent")).hasSize(3);

        @SuppressWarnings("unchecked")
        List<Map<String, Object>> recent = (List<Map<String, Object>>) overview.get("recent");
        assertThat(recent.get(0)).containsEntry("timestamp", dayTwo.toString())
                .containsEntry("botId", "b2");
        assertThat(recorder.userSummary("u2", 10)).containsEntry("calls", 1L);
        assertThat(recorder.userSummary("missing", 10)).containsEntry("calls", 0L);
    }

    private static TokenUsage usage(String userId, String botId, String taskId, String provider,
            String model, String source, long prompt, long completion, long cached,
            Instant timestamp) {
        return new TokenUsage(provider, model, source, userId, botId, taskId, "run-" + taskId,
                "agent", prompt, completion, prompt + completion, cached, 0, 0, 0d, false,
                timestamp, Map.of());
    }

    @Test
    void ignoresNullAndKeepsCountersExact() {
        TokenUsageRecorder recorder = new TokenUsageRecorder(provider(new CapturingEvents()));
        recorder.record(null);
        recorder.aggregateOnly(null);

        assertThat(recorder.summary()).containsEntry("calls", 0L);
    }

    private static ObjectProvider<PlatformEventService> provider(PlatformEventService service) {
        return new ObjectProvider<>() {
            @Override
            public PlatformEventService getObject() {
                return service;
            }

            @Override
            public PlatformEventService getObject(Object... args) {
                return service;
            }

            @Override
            public PlatformEventService getIfAvailable() {
                return service;
            }

            @Override
            public PlatformEventService getIfUnique() {
                return service;
            }
        };
    }

    private static final class CapturingEvents implements PlatformEventService {

        private final List<PlatformEvent> events = new ArrayList<>();

        @Override
        public Mono<PlatformEvent> publish(PlatformEvent event) {
            events.add(event);
            return Mono.just(event);
        }

        @Override
        public Mono<PlatformEvent> emit(String userId, String botId, String taskId, String runId,
                String agentId, String parentAgentId, PlatformEventType type,
                Map<String, Object> payload) {
            PlatformEvent event = new PlatformEvent("evt", events.size() + 1, userId, botId,
                    taskId, runId, agentId, parentAgentId, type, payload, Instant.now());
            events.add(event);
            return Mono.just(event);
        }

        @Override
        public Flux<PlatformEvent> streamTask(String taskId, String lastEventId) {
            return Flux.empty();
        }

        @Override
        public Flux<PlatformEvent> streamUser(String userId, String lastEventId) {
            return Flux.empty();
        }
    }
}
