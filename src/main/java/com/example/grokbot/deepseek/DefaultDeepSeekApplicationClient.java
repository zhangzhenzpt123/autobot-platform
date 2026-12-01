package com.example.grokbot.deepseek;

import com.example.grokbot.common.error.InvalidRequestException;
import com.example.grokbot.common.error.RuntimeExecutionException;
import com.example.grokbot.common.util.JsonUtils;
import com.example.grokbot.common.util.Texts;
import com.example.grokbot.deepseek.DeepSeekAppModels.*;
import com.example.grokbot.infrastructure.model.LlmSettings;
import com.example.grokbot.infrastructure.model.LlmSettingsService;
import com.fasterxml.jackson.databind.JsonNode;
import java.io.ByteArrayInputStream;
import java.util.List;
import java.util.Map;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.client.MultipartBodyBuilder;
import org.springframework.stereotype.Component;
import org.springframework.web.reactive.function.client.WebClient;
import org.springframework.web.reactive.function.client.WebClientResponseException;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;

/** WebClient implementation of the DeepSeek application APIs. */
@Component
public class DefaultDeepSeekApplicationClient implements DeepSeekApplicationClient {

    private final LlmSettingsService settings;
    private final WebClient webClient;

    public DefaultDeepSeekApplicationClient(LlmSettingsService settings) {
        this.settings = settings;
        this.webClient = WebClient.builder()
                .codecs(codecs -> codecs.defaultCodecs().maxInMemorySize(110 * 1024 * 1024))
                .build();
    }

    @Override
    public Status status() {
        LlmSettings current = settings.current();
        boolean configured = current != null && !Texts.isBlank(current.apiKey());
        return new Status(configured,
                current == null ? "deterministic" : current.provider(),
                current == null ? "https://api.deepseek.com" : current.baseUrl(),
                current == null ? "" : current.model(),
                List.of("web_search", "fetch", "files", "ocr", "asr", "tts", "safety"));
    }

    @Override
    public Mono<SearchResponse> search(SearchRequest request) {
        if (request == null || Texts.isBlank(request.query())) {
            return Mono.error(new InvalidRequestException("搜索词不能为空"));
        }
        return postJson("/v1/tools/search", request, SearchResponse.class);
    }

    @Override
    public Mono<FetchResponse> fetch(FetchRequest request) {
        if (request == null || Texts.isBlank(request.url())) {
            return Mono.error(new InvalidRequestException("URL 不能为空"));
        }
        return postJson("/v1/tools/fetch", request, FetchResponse.class);
    }

    @Override
    public Mono<AsrResponse> transcribe(String fileName, byte[] audio) {
        if (audio == null || audio.length == 0) {
            return Mono.error(new InvalidRequestException("音频文件不能为空"));
        }
        MultipartBodyBuilder form = new MultipartBodyBuilder();
        form.part("file", new NamedByteArrayResource(audio, fileName));
        return postMultipart("/v1/tools/asr", form, AsrResponse.class);
    }

    @Override
    public Mono<byte[]> synthesize(TtsRequest request) {
        if (request == null || Texts.isBlank(request.text())) {
            return Mono.error(new InvalidRequestException("朗读文本不能为空"));
        }
        return requireConfigured()
                .flatMap(setting -> webClient.post()
                        .uri(endpoint("/v1/tools/tts"))
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + setting.apiKey())
                        .contentType(MediaType.APPLICATION_JSON)
                        .bodyValue(request)
                        .retrieve()
                        .bodyToMono(byte[].class)
                        .onErrorMap(WebClientResponseException.class,
                                error -> mapUpstream("语音合成", error)));
    }

    @Override
    public Mono<OcrResponse> ocr(String fileName, byte[] content, String purpose) {
        if (content == null || content.length == 0) {
            return Mono.error(new InvalidRequestException("待识别文件不能为空"));
        }
        MultipartBodyBuilder form = new MultipartBodyBuilder();
        form.part("purpose", purpose == null ? "text_recognition" : purpose);
        form.part("file", new NamedByteArrayResource(content, fileName));
        return postMultipart("/v1/tools/ocr", form, OcrResponse.class);
    }

    @Override
    public Mono<FileInfo> uploadFile(String fileName, byte[] content, String purpose) {
        if (content == null || content.length == 0) {
            return Mono.error(new InvalidRequestException("上传文件不能为空"));
        }
        MultipartBodyBuilder form = new MultipartBodyBuilder();
        form.part("purpose", purpose == null ? "user_data" : purpose);
        form.part("file", new NamedByteArrayResource(content, fileName));
        return postMultipart("/files", form, FileInfo.class);
    }

    @Override
    public Mono<SafetyResult> safetyCheck(String text) {
        if (Texts.isBlank(text)) {
            return Mono.error(new InvalidRequestException("待审核文本不能为空"));
        }
        return requireConfigured().flatMap(setting -> {
            Map<String, Object> body = Map.of(
                    "model", setting.model(),
                    "messages", List.of(
                            Map.of("role", "system", "content", "仅做内容安全校验，直接回复 OK。"),
                            Map.of("role", "user", "content", text)),
                    "safety_check", Map.of("level", "high"),
                    "max_tokens", 8,
                    "temperature", 0,
                    "stream", false);
            return webClient.post()
                    .uri(endpoint("/chat/completions"))
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + setting.apiKey())
                    .contentType(MediaType.APPLICATION_JSON)
                    .bodyValue(body)
                    .retrieve()
                    .bodyToMono(String.class)
                    .map(raw -> parseSafety(raw, setting.model()))
                    .onErrorResume(WebClientResponseException.class, error -> {
                        String detail = error.getResponseBodyAsString();
                        if (error.getStatusCode().value() == 400
                                && detail != null && detail.toLowerCase().contains("risk")) {
                            return Mono.just(new SafetyResult(false,
                                    "输入内容未通过 DeepSeek 安全审核", setting.model(), Map.of()));
                        }
                        return Mono.error(mapUpstream("内容安全审核", error));
                    });
        });
    }

    private SafetyResult parseSafety(String raw, String model) {
        try {
            JsonNode root = JsonUtils.mapper().readTree(raw);
            JsonNode choice = root.path("choices").path(0);
            String finish = choice.path("finish_reason").asText("");
            String content = choice.path("message").path("content").asText("");
            JsonNode refusal = choice.path("message").path("refusal");
            boolean blocked = "content_filter".equals(finish)
                    || (refusal != null && !refusal.isNull() && !refusal.asText().isBlank());
            if (blocked) {
                return new SafetyResult(false,
                        refusal == null || refusal.isNull() ? "输出未通过内容安全审核" : refusal.asText(),
                        model, Map.of());
            }
            return new SafetyResult(true, "通过内容安全审核", model, Map.of());
        } catch (Exception error) {
            throw new RuntimeExecutionException("解析 DeepSeek 安全审核结果失败", error);
        }
    }

    private <T> Mono<T> postJson(String path, Object body, Class<T> type) {
        return requireConfigured().flatMap(setting -> webClient.post()
                .uri(endpoint(path))
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + setting.apiKey())
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(body)
                .retrieve()
                .bodyToMono(type)
                .onErrorMap(WebClientResponseException.class,
                        error -> mapUpstream("DeepSeek 应用 API", error)));
    }

    private <T> Mono<T> postMultipart(String path, MultipartBodyBuilder form, Class<T> type) {
        return requireConfigured().flatMap(setting -> webClient.post()
                .uri(endpoint(path))
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + setting.apiKey())
                .contentType(MediaType.MULTIPART_FORM_DATA)
                .bodyValue(form.build())
                .retrieve()
                .bodyToMono(type)
                .onErrorMap(WebClientResponseException.class,
                        error -> mapUpstream("DeepSeek 文件 API", error)));
    }

    private Mono<LlmSettings> requireConfigured() {
        LlmSettings current = settings.current();
        if (current == null || Texts.isBlank(current.apiKey())) {
            return Mono.error(new InvalidRequestException(
                    "未配置 DeepSeek API Key，请先在「大模型配置」中填写"));
        }
        return Mono.just(current);
    }

    private String endpoint(String path) {
        String base = settings.current().baseUrl();
        if (base == null || base.isBlank()) {
            base = "https://api.deepseek.com";
        }
        return base.replaceAll("/+$", "") + path;
    }

    private RuntimeException mapUpstream(String action, WebClientResponseException error) {
        String detail = error.getResponseBodyAsString();
        String message = detail == null || detail.isBlank() ? error.getMessage() : detail;
        if (message.length() > 600) {
            message = message.substring(0, 600);
        }
        if (error.getStatusCode().is4xxClientError()) {
            return new InvalidRequestException(action + "失败（HTTP " + error.getStatusCode().value()
                    + "）：" + message);
        }
        return new RuntimeExecutionException(action + "失败：" + message);
    }

    /** Multipart resource with a filename so DeepSeek can infer the file type. */
    private static final class NamedByteArrayResource extends ByteArrayResource {
        private final String filename;

        private NamedByteArrayResource(byte[] bytes, String filename) {
            super(bytes);
            this.filename = filename == null || filename.isBlank() ? "upload.bin" : filename;
        }

        @Override
        public String getFilename() {
            return filename;
        }
    }
}
