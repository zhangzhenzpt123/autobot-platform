package com.example.grokbot.usage;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.metadata.Usage;

class TokenUsageTest {

    @Test
    void normalisesDeepSeekSnakeCaseUsageWithCacheHits() {
        TokenUsage usage = TokenUsage.fromMap(Map.of(
                "prompt_tokens", 1000,
                "completion_tokens", 250,
                "total_tokens", 1250,
                "prompt_cache_hit_tokens", 800,
                "prompt_cache_miss_tokens", 200,
                "prompt_tokens_details", Map.of("cached_tokens", 800)),
                "deepseek", "deepseek-chat", "gateway:deliverable-repair",
                "u1", "b1", "t1", "r1", "a1");

        assertThat(usage.promptTokens()).isEqualTo(1000);
        assertThat(usage.inputTokens()).isEqualTo(1000);
        assertThat(usage.completionTokens()).isEqualTo(250);
        assertThat(usage.outputTokens()).isEqualTo(250);
        assertThat(usage.totalTokens()).isEqualTo(1250);
        assertThat(usage.cachedTokens()).isEqualTo(800);
        assertThat(usage.cacheMissTokens()).isEqualTo(200);
        assertThat(usage.cacheHitRate()).isCloseTo(0.8, org.assertj.core.data.Offset.offset(0.0001));
        assertThat(usage.cacheHitPercent()).isEqualTo(80.0);
        assertThat(usage.source()).isEqualTo("gateway:deliverable-repair");
    }

    @Test
    void derivesTotalsWhenProvidersOmitThem() {
        TokenUsage usage = TokenUsage.fromMap(Map.of(
                "input_tokens", 40, "output_tokens", 60, "cache_hit_tokens", 10),
                "openai", "gpt", "gateway:brain", null, null, null, null, null);

        assertThat(usage.totalTokens()).isEqualTo(100);
        assertThat(usage.cacheHitRate()).isCloseTo(0.25, org.assertj.core.data.Offset.offset(0.0001));
    }

    @Test
    void payloadExposesTheFullPictureAndOmitsNullScope() {
        TokenUsage usage = TokenUsage.fromMap(Map.of("prompt_tokens", 200, "completion_tokens", 50),
                "deepseek", "deepseek-chat", "gateway:repair", null, null, "task-1", null, null);

        Map<String, Object> payload = usage.toPayload();
        assertThat(payload).containsKeys("promptTokens", "completionTokens", "totalTokens",
                "cachedTokens", "cacheHitTokens", "cacheMissTokens", "cacheHitRate",
                "cacheHitPercent", "inputTokens", "outputTokens", "provider", "model",
                "source", "taskId", "estimated", "timestamp");
        assertThat(payload).doesNotContainKeys("userId", "runId", "agentId");
        assertThat(payload.get("cacheHitPercent")).isEqualTo(0.0);
    }

    @Test
    void aggregatesCallsWithWeightedCacheRate() {
        TokenUsage first = TokenUsage.fromMap(Map.of("prompt_tokens", 100, "completion_tokens", 20,
                "cached_tokens", 80), "deepseek", "deepseek-chat", "agent:agentscope",
                "u", null, "t", "r1", "a");
        TokenUsage second = TokenUsage.fromMap(Map.of("prompt_tokens", 300, "completion_tokens", 40,
                "cached_tokens", 100), "deepseek", "deepseek-chat", "agent:agentscope",
                "u", null, "t", "r2", "a");

        TokenUsage total = first.plus(second);

        assertThat(total.promptTokens()).isEqualTo(400);
        assertThat(total.completionTokens()).isEqualTo(60);
        assertThat(total.cachedTokens()).isEqualTo(180);
        assertThat(total.cacheHitRate()).isCloseTo(0.45,
                org.assertj.core.data.Offset.offset(0.0001));
    }

    @Test
    void normalisesSpringAiUsageIncludingCacheRead() {
        Usage usage = new Usage() {
            @Override
            public Integer getPromptTokens() {
                return 1000;
            }

            @Override
            public Integer getCompletionTokens() {
                return 200;
            }

            @Override
            public Object getNativeUsage() {
                return null;
            }

            @Override
            public Long getCacheReadInputTokens() {
                return 600L;
            }
        };

        TokenUsage normalised = TokenUsage.fromSpringAi(usage, "spring-ai", "deepseek-chat",
                "gateway:ensemble", null, null, null, null, null);

        assertThat(normalised.totalTokens()).isEqualTo(1200);
        assertThat(normalised.cachedTokens()).isEqualTo(600);
        assertThat(normalised.cacheHitRate()).isCloseTo(0.6,
                org.assertj.core.data.Offset.offset(0.0001));
        assertThat(normalised.estimated()).isFalse();
    }

    @Test
    void normalisesAgentScopeUsage() {
        var scopeUsage = io.agentscope.core.model.ChatUsage.builder()
                .inputTokens(120)
                .outputTokens(80)
                .cachedTokens(40)
                .reasoningTokens(12)
                .build();

        TokenUsage usage = TokenUsage.fromAgentScope(scopeUsage, "agentscope", "deepseek-chat",
                "agent:agentscope", "u", "b", "t", "r", "a");

        assertThat(usage.promptTokens()).isEqualTo(120);
        assertThat(usage.completionTokens()).isEqualTo(80);
        assertThat(usage.cachedTokens()).isEqualTo(40);
        assertThat(usage.reasoningTokens()).isEqualTo(12);
        assertThat(usage.totalTokens()).isGreaterThanOrEqualTo(200);
        assertThat(usage.cacheHitRate()).isCloseTo(1d / 3d,
                org.assertj.core.data.Offset.offset(0.0001));
    }
}
