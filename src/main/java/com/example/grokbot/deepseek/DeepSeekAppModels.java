package com.example.grokbot.deepseek;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.fasterxml.jackson.databind.annotation.JsonNaming;
import java.util.List;
import java.util.Map;

/** DTOs of the DeepSeek application APIs (search, fetch, files, OCR, ASR, TTS, safety). */
public final class DeepSeekAppModels {

    private DeepSeekAppModels() {
    }

    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record SearchRequest(String query, Integer count, String oriQuestion,
            String localization, Boolean needContent) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    public record SearchResult(
            @JsonProperty("rerank_score") Double rerankScore,
            String title,
            String url,
            String snippet,
            String summary,
            String content,
            String siteName,
            String siteIcon,
            String date,
            Integer authority) {
    }

    public record SearchResponse(List<SearchResult> results) {
        public SearchResponse {
            results = results == null ? List.of() : List.copyOf(results);
        }
    }

    public record FetchRequest(String url) {
    }

    public record FetchResponse(String title, String content) {
        public FetchResponse {
            content = content == null ? "" : content;
        }
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    public record AsrResponse(@JsonProperty("request_id") String requestId, String text,
            @JsonProperty("duration_ms") Long durationMs) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    public record OcrPage(Integer index, String text, @JsonProperty("finish_reason") String finishReason) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    public record OcrUsage(@JsonProperty("input_tokens") Integer inputTokens,
            @JsonProperty("output_tokens") Integer outputTokens,
            @JsonProperty("total_tokens") Integer totalTokens) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    public record OcrResponse(String id, String object, Long created, String purpose,
            @JsonProperty("page_count") Integer pageCount, List<OcrPage> pages, OcrUsage usage) {
        public OcrResponse {
            pages = pages == null ? List.of() : List.copyOf(pages);
        }
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    public record FileInfo(String id, String object, Long bytes,
            @JsonProperty("created_at") Long createdAt, String filename, String purpose,
            @JsonProperty("expires_at") Long expiresAt) {
    }

    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record TtsRequest(String text, String voiceId, String format, Boolean filterMarkdown) {
    }

    public record SafetyCheckRequest(String text) {
    }

    public record SafetyResult(boolean allowed, String reason, String model,
            Map<String, Object> usage) {
        public SafetyResult {
            usage = usage == null ? Map.of() : Map.copyOf(usage);
        }
    }

    public record Status(boolean configured, String provider, String baseUrl, String model,
            List<String> features) {
    }
}
