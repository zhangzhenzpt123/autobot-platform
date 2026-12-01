package com.example.grokbot.tool.executor.browser;

import com.example.grokbot.common.enums.RiskLevel;
import com.example.grokbot.sandbox.SandboxRuntime;
import com.example.grokbot.sandbox.domain.BrowserRequest;
import com.example.grokbot.sandbox.domain.BrowserSession;
import com.example.grokbot.tool.ToolExecutor;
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

/** Opens a browser session inside the sandbox (HIGH risk: reaches the network/real UI). */
@Component
public class BrowserNavigateTool implements ToolExecutor, ToolDefinitionProvider {

    public static final String TOOL_ID = "browser.navigate";

    private final ObjectProvider<SandboxRuntime> sandboxRuntime;

    public BrowserNavigateTool(ObjectProvider<SandboxRuntime> sandboxRuntime) {
        this.sandboxRuntime = sandboxRuntime;
    }

    @Override
    public String toolId() {
        return TOOL_ID;
    }

    @Override
    public ToolDefinition definition() {
        return ToolDefinitions.of(TOOL_ID, "Browser navigate",
                "Open a URL in a browser session bound to the sandbox.",
                ToolCategory.BROWSER, RiskLevel.HIGH,
                Map.of(
                        "url", ToolDefinitions.property("string", "Absolute URL to open"),
                        "headless", ToolDefinitions.property("boolean", "Run headless", true),
                        "width", ToolDefinitions.property("integer", "Viewport width", 1280),
                        "height", ToolDefinitions.property("integer", "Viewport height", 800),
                        "sandboxId", ToolDefinitions.property("string", "Optional existing sandbox id")),
                List.of("url"), Map.of("sandboxRequired", true, "requiresNetwork", true));
    }

    @Override
    public Mono<ToolExecutionResult> execute(ToolExecutionContext context, Map<String, Object> arguments) {
        SandboxRuntime runtime = sandboxRuntime.getIfAvailable();
        if (runtime == null) {
            return Mono.just(ToolExecutionResult.failure("Sandbox runtime is not available"));
        }
        return Mono.defer(() -> {
            String url = Args.requireString(arguments, "url");
            BrowserRequest request = new BrowserRequest(url,
                    Args.boolValue(arguments, "headless", true),
                    Math.max(320, Args.intValue(arguments, "width", 1280)),
                    Math.max(240, Args.intValue(arguments, "height", 800)), Map.of());
            return SandboxSupport.sandboxId(sandboxRuntime, context)
                    .flatMap(sandboxId -> runtime.openBrowser(sandboxId, request))
                    .subscribeOn(Schedulers.boundedElastic())
                    .map(this::toResult);
        }).onErrorResume(error -> Mono.just(ToolExecutionResult.failure(
                error.getMessage() == null ? error.getClass().getSimpleName() : error.getMessage())));
    }

    private ToolExecutionResult toResult(BrowserSession session) {
        Map<String, Object> output = new LinkedHashMap<>();
        output.put("sessionId", session.sessionId());
        output.put("sandboxId", session.sandboxId());
        output.put("provider", session.provider());
        output.put("currentUrl", session.currentUrl());
        output.put("status", session.status());
        return new ToolExecutionResult(true, output, null, List.of(),
                Map.of("sessionId", session.sessionId()), 0);
    }
}
