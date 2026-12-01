package com.example.grokbot.tool.custom;

import static org.assertj.core.api.Assertions.assertThat;

import com.example.grokbot.common.enums.RiskLevel;
import com.example.grokbot.tool.domain.ToolExecutionResult;
import com.sun.net.httpserver.HttpServer;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class CustomHttpToolExecutorTest {

    private HttpServer server;
    private String baseUrl;

    @BeforeEach
    void startServer() throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/echo", exchange -> {
            String body = new String(exchange.getRequestBody().readAllBytes(),
                    StandardCharsets.UTF_8);
            String response = "{\"method\":\"" + exchange.getRequestMethod()
                    + "\",\"query\":\"" + exchange.getRequestURI().getQuery()
                    + "\",\"tenant\":\""
                    + exchange.getRequestHeaders().getFirst("X-Tenant")
                    + "\",\"body\":" + (body.isBlank() ? "null" : body) + "}";
            byte[] bytes = response.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, bytes.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(bytes);
            }
        });
        server.start();
        baseUrl = "http://127.0.0.1:" + server.getAddress().getPort();
    }

    @AfterEach
    void stopServer() {
        if (server != null) {
            server.stop(0);
        }
    }

    @Test
    void rendersQueryHeaderAndBodyTemplates() {
        CustomToolDefinition get = definition("GET", baseUrl + "/echo?city={{city}}", "",
                Map.of("X-Tenant", "{{tenant}}"));
        ToolExecutionResult result = new CustomHttpToolExecutor("custom.echo", get, 20_000)
                .execute(null, Map.of("city", "上海", "tenant", "acme")).block();

        assertThat(result).isNotNull();
        assertThat(result.success()).isTrue();
        String body = String.valueOf(((Map<?, ?>) result.output()).get("body"));
        assertThat(body).contains("\"method\":\"GET\"");
        assertThat(URLDecoder.decode(body, StandardCharsets.UTF_8))
                .contains("city=上海").contains("acme");

        CustomToolDefinition post = definition("POST", baseUrl + "/echo", "{\"city\":\"{{city}}\"}",
                Map.of("X-Tenant", "{{tenant}}"));
        ToolExecutionResult posted = new CustomHttpToolExecutor("custom.echo", post, 20_000)
                .execute(null, Map.of("city", "北京", "tenant", "acme")).block();

        assertThat(posted).isNotNull();
        assertThat(posted.success()).isTrue();
        assertThat(String.valueOf(((Map<?, ?>) posted.output()).get("body")))
                .contains("\"city\":\"北京\"");
    }

    private CustomToolDefinition definition(String method, String url, String body,
            Map<String, String> headers) {
        String now = Instant.now().toString();
        return new CustomToolDefinition("ctool_1", "custom.echo", "echo", "demo", method, url,
                headers, body,
                Map.of("type", "object", "properties", Map.of("city", Map.of("type", "string"))),
                RiskLevel.HIGH, true, now, now);
    }
}
