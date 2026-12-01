package com.example.grokbot.tool.custom;

import com.example.grokbot.common.util.JsonUtils;
import com.example.grokbot.common.util.Texts;
import com.example.grokbot.tool.ToolExecutor;
import com.example.grokbot.tool.domain.ToolExecutionContext;
import com.example.grokbot.tool.domain.ToolExecutionResult;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;

/**
 * Executes a user-defined HTTP tool: renders {@code {{arg}}} placeholders into URL, headers and
 * body, performs the request and returns a compact result. Every call still passes through the
 * platform policy/approval pipeline before reaching this executor.
 */
public final class CustomHttpToolExecutor implements ToolExecutor {

    private static final Pattern PLACEHOLDER = Pattern.compile("\\{\\{\\s*([A-Za-z0-9_.-]+)\\s*}}");

    private final String toolId;
    private final CustomToolDefinition definition;
    private final int maxOutputChars;
    private final HttpClient client;

    public CustomHttpToolExecutor(String toolId, CustomToolDefinition definition,
            int maxOutputChars) {
        this.toolId = toolId;
        this.definition = definition;
        this.maxOutputChars = Math.max(2_000, maxOutputChars);
        this.client = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(10))
                .build();
    }

    @Override
    public String toolId() {
        return toolId;
    }

    @Override
    public Mono<ToolExecutionResult> execute(ToolExecutionContext context,
            Map<String, Object> arguments) {
        Map<String, Object> args = arguments == null ? Map.of() : arguments;
        return Mono.fromCallable(() -> call(args))
                .subscribeOn(Schedulers.boundedElastic());
    }

    private ToolExecutionResult call(Map<String, Object> args) {
        long started = System.currentTimeMillis();
        try {
            String url = render(definition.url(), args, true);
            HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(url))
                    .timeout(Duration.ofSeconds(20));
            for (Map.Entry<String, String> header : definition.headers().entrySet()) {
                builder.header(header.getKey(), render(header.getValue(), args, false));
            }
            String method = definition.method();
            String body = renderBody(method, args);
            if (body != null) {
                builder.method(method, HttpRequest.BodyPublishers.ofString(body,
                        StandardCharsets.UTF_8));
                if (!definition.headers().keySet().stream()
                        .anyMatch(name -> "content-type".equalsIgnoreCase(name))) {
                    builder.header("Content-Type", "application/json");
                }
            } else {
                builder.method(method, HttpRequest.BodyPublishers.noBody());
            }
            HttpResponse<String> response = client.send(builder.build(),
                    HttpResponse.BodyHandlers.ofString());
            String responseBody = Texts.truncate(response.body() == null ? "" : response.body(),
                    maxOutputChars);
            long elapsed = System.currentTimeMillis() - started;
            Map<String, Object> metadata = new LinkedHashMap<>();
            metadata.put("custom", true);
            metadata.put("status", response.statusCode());
            metadata.put("url", url);
            if (response.statusCode() >= 200 && response.statusCode() < 300) {
                Map<String, Object> output = new LinkedHashMap<>();
                output.put("status", response.statusCode());
                output.put("body", responseBody);
                return new ToolExecutionResult(true, output, null, java.util.List.of(),
                        metadata, elapsed);
            }
            return new ToolExecutionResult(false, null,
                    "HTTP " + response.statusCode() + ": " + responseBody,
                    java.util.List.of(), metadata, elapsed);
        } catch (InterruptedException error) {
            Thread.currentThread().interrupt();
            return ToolExecutionResult.failure("Custom tool interrupted: " + error.getMessage());
        } catch (Exception error) {
            return ToolExecutionResult.failure("Custom tool call failed: "
                    + (error.getMessage() == null ? error.getClass().getSimpleName()
                            : error.getMessage()));
        }
    }

    private String renderBody(String method, Map<String, Object> args) throws Exception {
        if ("GET".equals(method) || "HEAD".equals(method) || "DELETE".equals(method)) {
            return null;
        }
        String template = definition.bodyTemplate();
        if (Texts.isBlank(template)) {
            return JsonUtils.mapper().writeValueAsString(args);
        }
        return render(template, args, false);
    }

    private static String render(String template, Map<String, Object> args, boolean urlEncode) {
        if (template == null || template.isEmpty()) {
            return "";
        }
        Matcher matcher = PLACEHOLDER.matcher(template);
        StringBuilder result = new StringBuilder();
        while (matcher.find()) {
            Object value = args.get(matcher.group(1));
            String text = value == null ? "" : String.valueOf(value);
            String replacement = urlEncode
                    ? URLEncoder.encode(text, StandardCharsets.UTF_8) : text;
            matcher.appendReplacement(result, Matcher.quoteReplacement(replacement));
        }
        matcher.appendTail(result);
        return result.toString();
    }
}
