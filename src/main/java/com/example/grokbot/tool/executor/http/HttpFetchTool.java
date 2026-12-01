package com.example.grokbot.tool.executor.http;

import com.example.grokbot.common.enums.RiskLevel;
import com.example.grokbot.common.error.InvalidRequestException;
import com.example.grokbot.common.util.Texts;
import com.example.grokbot.tool.ToolExecutor;
import com.example.grokbot.tool.config.ToolProperties;
import com.example.grokbot.tool.domain.ToolCategory;
import com.example.grokbot.tool.domain.ToolDefinition;
import com.example.grokbot.tool.domain.ToolExecutionContext;
import com.example.grokbot.tool.domain.ToolExecutionResult;
import com.example.grokbot.tool.executor.Args;
import com.example.grokbot.tool.executor.ToolDefinitionProvider;
import com.example.grokbot.tool.executor.ToolDefinitions;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;

/**
 * HTTP fetch tool: allowlist aware, bounded timeout, truncated response. The default allowlist is
 * empty which denies every outbound request (offline first); add hosts under
 * {@code grokbot.tool.http.allowed-hosts} to enable a specific integration. Blocking
 * {@link HttpClient} calls always run on the bounded elastic scheduler.
 */
@Component
public class HttpFetchTool implements ToolExecutor, ToolDefinitionProvider {

    public static final String TOOL_ID = "http.fetch";

    private final ToolProperties properties;
    private volatile HttpClient client;

    public HttpFetchTool(ToolProperties properties) {
        this.properties = properties;
    }

    @Override
    public String toolId() {
        return TOOL_ID;
    }

    @Override
    public ToolDefinition definition() {
        return ToolDefinitions.of(TOOL_ID, "HTTP fetch",
                "Fetch an HTTP(S) resource from an allowlisted host and return the truncated body.",
                ToolCategory.HTTP, RiskLevel.MEDIUM,
                Map.of(
                        "url", ToolDefinitions.property("string", "Absolute http(s) URL"),
                        "method", ToolDefinitions.property("string", "HTTP method", "GET"),
                        "headers", ToolDefinitions.property("object", "Optional request headers"),
                        "body", ToolDefinitions.property("string", "Optional request body")),
                List.of("url"), Map.of("requiresNetwork", true));
    }

    @Override
    public Mono<ToolExecutionResult> execute(ToolExecutionContext context, Map<String, Object> arguments) {
        return Mono.defer(() -> {
            String url = Args.requireString(arguments, "url");
            URI uri;
            try {
                uri = URI.create(url);
            } catch (IllegalArgumentException error) {
                throw new InvalidRequestException("Invalid URL: " + url);
            }
            String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
            if (!scheme.equals("http") && !scheme.equals("https")) {
                throw new InvalidRequestException("Only http(s) URLs are supported: " + url);
            }
            String host = uri.getHost();
            if (host == null || host.isBlank()) {
                throw new InvalidRequestException("URL must contain a host: " + url);
            }
            if (!isAllowed(host)) {
                return Mono.just(ToolExecutionResult.denied(
                        "Host '" + host + "' is not allowlisted (grokbot.tool.http.allowed-hosts)"));
            }
            String method = Args.string(arguments, "method", "GET").toUpperCase(Locale.ROOT);
            String body = Args.string(arguments, "body", null);
            Map<String, String> headers = Args.stringMap(arguments, "headers");
            return Mono.fromCallable(() -> fetch(host, uri, method, body, headers))
                    .subscribeOn(Schedulers.boundedElastic());
        }).onErrorResume(error -> Mono.just(ToolExecutionResult.failure(
                error.getMessage() == null ? error.getClass().getSimpleName() : error.getMessage())));
    }

    private ToolExecutionResult fetch(String host, URI uri, String method, String body,
            Map<String, String> headers) throws IOException, InterruptedException {
        long started = System.nanoTime();
        HttpRequest.Builder builder = HttpRequest.newBuilder(uri)
                .timeout(properties.getHttp().getTimeout())
                .header("User-Agent", properties.getHttp().getUserAgent())
                .header("Accept", "text/html,application/json,text/plain,*/*");
        headers.forEach(builder::header);
        switch (method) {
            case "GET" -> builder.GET();
            case "HEAD" -> builder.method("HEAD", HttpRequest.BodyPublishers.noBody());
            case "POST", "PUT", "PATCH", "DELETE" -> builder.method(method,
                    body == null ? HttpRequest.BodyPublishers.noBody()
                            : HttpRequest.BodyPublishers.ofString(body));
            default -> throw new InvalidRequestException("Unsupported HTTP method: " + method);
        }
        HttpResponse<InputStream> response = client().send(builder.build(),
                HttpResponse.BodyHandlers.ofInputStream());
        String contentType = response.headers().firstValue("content-type").orElse("");
        int maxChars = Math.max(4096, properties.getHttp().getMaxResponseChars());
        int maxBytes = Math.max(8192, maxChars * 4);
        byte[] responseBytes;
        boolean streamTruncated;
        try (InputStream stream = response.body()) {
            Limited limited = readLimited(stream, maxBytes);
            responseBytes = limited.bytes();
            streamTruncated = limited.truncated();
        }
        String rawBody = new String(responseBytes, charset(contentType));
        String truncatedBody = Texts.truncate(rawBody, maxChars);
        boolean truncated = streamTruncated || truncatedBody.length() < rawBody.length();
        Map<String, Object> output = new LinkedHashMap<>();
        output.put("url", uri.toString());
        output.put("host", host);
        output.put("status", response.statusCode());
        output.put("contentType", contentType);
        output.put("body", truncatedBody);
        output.put("truncated", truncated);
        output.put("durationMs", (System.nanoTime() - started) / 1_000_000L);
        String location = response.headers().firstValue("location").orElse("");
        if (!location.isBlank()) {
            output.put("location", Texts.truncate(location, 500));
        }
        boolean success = response.statusCode() < 400;
        return new ToolExecutionResult(success, output,
                success ? null : "HTTP status " + response.statusCode(), List.of(),
                Map.of("status", response.statusCode()), 0);
    }

    private static Limited readLimited(InputStream stream, int maxBytes) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buffer = new byte[8192];
        int read;
        while ((read = stream.read(buffer)) != -1) {
            int remaining = maxBytes - out.size();
            if (read > remaining) {
                out.write(buffer, 0, Math.max(0, remaining));
                return new Limited(out.toByteArray(), true);
            }
            out.write(buffer, 0, read);
        }
        return new Limited(out.toByteArray(), false);
    }

    private static Charset charset(String contentType) {
        if (contentType == null || contentType.isBlank()) {
            return StandardCharsets.UTF_8;
        }
        String lower = contentType.toLowerCase(Locale.ROOT);
        int index = lower.indexOf("charset=");
        if (index < 0) {
            return StandardCharsets.UTF_8;
        }
        String name = contentType.substring(index + "charset=".length());
        int semicolon = name.indexOf(';');
        if (semicolon >= 0) {
            name = name.substring(0, semicolon);
        }
        name = name.strip().replace("\"", "").replace("'", "");
        try {
            return Charset.forName(name);
        } catch (RuntimeException error) {
            return StandardCharsets.UTF_8;
        }
    }

    private boolean isAllowed(String host) {
        List<String> allowedHosts = properties.getHttp().getAllowedHosts();
        if (allowedHosts == null || allowedHosts.isEmpty()) {
            return false;
        }
        String normalizedHost = host.toLowerCase(Locale.ROOT);
        for (String pattern : allowedHosts) {
            if (pattern == null || pattern.isBlank()) {
                continue;
            }
            String candidate = pattern.trim().toLowerCase(Locale.ROOT);
            if (candidate.equals(normalizedHost)) {
                return true;
            }
            if (candidate.startsWith("*.") && normalizedHost.endsWith(candidate.substring(1))) {
                return true;
            }
        }
        return false;
    }

    private record Limited(byte[] bytes, boolean truncated) {
    }

    private HttpClient client() {
        HttpClient current = client;
        if (current == null) {
            synchronized (this) {
                if (client == null) {
                    Duration timeout = properties.getHttp().getTimeout();
                    client = HttpClient.newBuilder()
                            .connectTimeout(timeout)
                            // Redirects are not followed: following a 30x would bypass the host
                            // allowlist and turn the tool into an SSRF primitive. Callers can
                            // fetch the returned Location explicitly (it is allowlisted again).
                            .followRedirects(HttpClient.Redirect.NEVER)
                            .build();
                }
                current = client;
            }
        }
        return current;
    }
}
