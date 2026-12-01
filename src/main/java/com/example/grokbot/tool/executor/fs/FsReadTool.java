package com.example.grokbot.tool.executor.fs;

import com.example.grokbot.common.enums.RiskLevel;
import com.example.grokbot.common.util.Texts;
import com.example.grokbot.sandbox.SandboxRuntime;
import com.example.grokbot.sandbox.domain.FileResult;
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
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;

/** Reads a UTF-8 file from the sandbox workspace (LOW risk, read only). */
@Component
public class FsReadTool implements ToolExecutor, ToolDefinitionProvider {

    public static final String TOOL_ID = "fs.read";

    private final ObjectProvider<SandboxRuntime> sandboxRuntime;
    private final ToolProperties properties;

    public FsReadTool(ObjectProvider<SandboxRuntime> sandboxRuntime, ToolProperties properties) {
        this.sandboxRuntime = sandboxRuntime;
        this.properties = properties;
    }

    @Override
    public String toolId() {
        return TOOL_ID;
    }

    @Override
    public ToolDefinition definition() {
        return ToolDefinitions.of(TOOL_ID, "Read file",
                "Read a UTF-8 text file from the sandbox workspace.",
                ToolCategory.FILESYSTEM, RiskLevel.LOW,
                Map.of(
                        "path", ToolDefinitions.property("string", "File path inside the sandbox"),
                        "sandboxId", ToolDefinitions.property("string", "Optional existing sandbox id")),
                List.of("path"), Map.of("sandboxRequired", true));
    }

    @Override
    public Mono<ToolExecutionResult> execute(ToolExecutionContext context, Map<String, Object> arguments) {
        SandboxRuntime runtime = sandboxRuntime.getIfAvailable();
        if (runtime == null) {
            return Mono.just(ToolExecutionResult.failure("Sandbox runtime is not available"));
        }
        return Mono.defer(() -> {
            String path = Args.requireString(arguments, "path");
            return SandboxSupport.sandboxId(sandboxRuntime, context)
                    .flatMap(sandboxId -> runtime.readFile(sandboxId, path))
                    .subscribeOn(Schedulers.boundedElastic())
                    .map(result -> toResult(path, result));
        }).onErrorResume(error -> Mono.just(ToolExecutionResult.failure(
                error.getMessage() == null ? error.getClass().getSimpleName() : error.getMessage())));
    }

    private ToolExecutionResult toResult(String path, FileResult file) {
        String raw = file.content() == null ? "" : new String(file.content(), StandardCharsets.UTF_8);
        String content = Texts.truncate(raw, properties.getMaxOutputChars());
        boolean truncated = content.length() < raw.length();
        Map<String, Object> output = new LinkedHashMap<>();
        output.put("path", path);
        output.put("content", content);
        output.put("sizeBytes", file.sizeBytes());
        output.put("truncated", truncated);
        output.put("mimeType", file.mimeType());
        return new ToolExecutionResult(true, output, null, List.of(),
                Map.of("truncated", truncated, "sizeBytes", file.sizeBytes()), 0);
    }
}
