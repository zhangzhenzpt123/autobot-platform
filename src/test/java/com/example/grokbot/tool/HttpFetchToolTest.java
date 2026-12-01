package com.example.grokbot.tool;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.example.grokbot.tool.config.ToolProperties;
import com.example.grokbot.tool.domain.ToolExecutionContext;
import com.example.grokbot.tool.executor.http.HttpFetchTool;
import java.util.Map;
import org.junit.jupiter.api.Test;
import reactor.test.StepVerifier;

class HttpFetchToolTest {

    private final HttpFetchTool tool = new HttpFetchTool(new ToolProperties());
    private final ToolExecutionContext context = new ToolExecutionContext("user-1", "bot-1", null, null,
            null, null, Map.of());

    @Test
    void emptyAllowlistDeniesOutboundRequests() {
        StepVerifier.create(tool.execute(context, Map.of("url", "https://example.com/data")))
                .assertNext(result -> {
                    assertFalse(result.success());
                    assertTrue(result.error().contains("DENIED"), result.error());
                    assertTrue(result.error().contains("not allowlisted"), result.error());
                })
                .verifyComplete();
    }

    @Test
    void nonHttpUrlsAreRejected() {
        StepVerifier.create(tool.execute(context, Map.of("url", "file:///etc/passwd")))
                .assertNext(result -> {
                    assertFalse(result.success());
                    assertTrue(result.error().contains("http"), result.error());
                })
                .verifyComplete();
    }

    @Test
    void missingUrlFailsCleanly() {
        StepVerifier.create(tool.execute(context, Map.of()))
                .assertNext(result -> {
                    assertFalse(result.success());
                    assertTrue(result.error().contains("url"), result.error());
                })
                .verifyComplete();
    }
}
