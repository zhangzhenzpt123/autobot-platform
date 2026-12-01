package com.example.grokbot.tool.executor.browser;

import com.example.grokbot.common.enums.RiskLevel;
import com.example.grokbot.common.util.Texts;
import com.example.grokbot.sandbox.BrowserRuntime;
import com.example.grokbot.sandbox.SandboxRuntime;
import com.example.grokbot.sandbox.domain.BrowserRequest;
import com.example.grokbot.tool.ToolExecutor;
import com.example.grokbot.tool.config.ToolProperties;
import com.example.grokbot.tool.domain.ToolCategory;
import com.example.grokbot.tool.domain.ToolDefinition;
import com.example.grokbot.tool.domain.ToolExecutionContext;
import com.example.grokbot.tool.domain.ToolExecutionResult;
import com.example.grokbot.tool.executor.Args;
import com.example.grokbot.tool.executor.SandboxSupport;
import com.example.grokbot.tool.executor.ToolDefinitionProvider;
import com.example.grokbot.tool.executor.ToolDefinitions;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;

/**
 * Extracts readable text from an open browser session (or opens a new session for the supplied
 * URL). HIGH risk because page content is untrusted external data.
 */
@Component
public class BrowserExtractTool implements ToolExecutor, ToolDefinitionProvider {

    public static final String TOOL_ID = "browser.extract";

    private final ObjectProvider<BrowserRuntime> browserRuntime;
    private final ObjectProvider<SandboxRuntime> sandboxRuntime;
    private final ToolProperties properties;

    public BrowserExtractTool(ObjectProvider<BrowserRuntime> browserRuntime,
            ObjectProvider<SandboxRuntime> sandboxRuntime, ToolProperties properties) {
        this.browserRuntime = browserRuntime;
        this.sandboxRuntime = sandboxRuntime;
        this.properties = properties;
    }

    @Override
    public String toolId() {
        return TOOL_ID;
    }

    @Override
    public ToolDefinition definition() {
        return ToolDefinitions.of(TOOL_ID, "Browser extract",
                "Extract the visible text of an open browser session (or of a URL).",
                ToolCategory.BROWSER, RiskLevel.HIGH,
                Map.of(
                        "sessionId", ToolDefinitions.property("string", "Existing browser session id"),
                        "url", ToolDefinitions.property("string", "URL to open when no session id is given"),
                        "sandboxId", ToolDefinitions.property("string", "Optional existing sandbox id")),
                List.of(), Map.of("requiresNetwork", true));
    }

    @Override
    public Mono<ToolExecutionResult> execute(ToolExecutionContext context, Map<String, Object> arguments) {
        BrowserRuntime browser = browserRuntime.getIfAvailable();
        if (browser == null) {
            return Mono.just(ToolExecutionResult.failure("Browser runtime is not available"));
        }
        return Mono.defer(() -> {
            String sessionId = Args.string(arguments, "sessionId", null);
            String url = Args.string(arguments, "url", null);
            Mono<String> sessionMono;
            if (sessionId != null && !sessionId.isBlank()) {
                sessionMono = Mono.just(sessionId);
            } else if (url != null && !url.isBlank()) {
                sessionMono = SandboxSupport.sandboxId(sandboxRuntime, context)
                        .flatMap(sandboxId -> browser.open(sandboxId, new BrowserRequest(url, true, 1280,
                                800, Map.of())))
                        .map(session -> session.sessionId());
            } else {
                return Mono.just(ToolExecutionResult.failure(
                        "Either sessionId or url is required for browser.extract"));
            }
            return sessionMono
                    .flatMap(id -> (url != null && !url.isBlank() ? browser.navigate(id, url) : Mono.empty())
                            .then(browser.extractText(id))
                            .map(text -> toResult(id, url, text)))
                    .subscribeOn(Schedulers.boundedElastic());
        }).onErrorResume(error -> Mono.just(ToolExecutionResult.failure(
                error.getMessage() == null ? error.getClass().getSimpleName() : error.getMessage())));
    }

    private ToolExecutionResult toResult(String sessionId, String url, String rawText) {
        String text = Texts.truncate(rawText == null ? "" : rawText, properties.getMaxOutputChars());
        Map<String, Object> output = new LinkedHashMap<>();
        output.put("sessionId", sessionId);
        output.put("url", url);
        output.put("text", text);
        output.put("truncated", text.length() < (rawText == null ? 0 : rawText.length()));
        return new ToolExecutionResult(true, output, null, List.of(),
                Map.of("truncated", text.length() < (rawText == null ? 0 : rawText.length())), 0);
    }
}
