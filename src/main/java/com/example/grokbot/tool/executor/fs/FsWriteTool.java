package com.example.grokbot.tool.executor.fs;

import com.example.grokbot.common.enums.RiskLevel;
import com.example.grokbot.sandbox.SandboxRuntime;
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

/** Writes content into the sandbox workspace (MEDIUM risk: mutates files). */
@Component
public class FsWriteTool implements ToolExecutor, ToolDefinitionProvider {

    public static final String TOOL_ID = "fs.write";

    private final ObjectProvider<SandboxRuntime> sandboxRuntime;

    public FsWriteTool(ObjectProvider<SandboxRuntime> sandboxRuntime) {
        this.sandboxRuntime = sandboxRuntime;
    }

    @Override
    public String toolId() {
        return TOOL_ID;
    }

    @Override
    public ToolDefinition definition() {
        return ToolDefinitions.of(TOOL_ID, "Write file",
                "Write UTF-8 text (or base64 bytes) to a file inside the sandbox workspace.",
                ToolCategory.FILESYSTEM, RiskLevel.MEDIUM,
                Map.of(
                        "path", ToolDefinitions.property("string", "Destination path inside the sandbox"),
                        "content", ToolDefinitions.property("string", "UTF-8 content"),
                        "base64Content", ToolDefinitions.property("string", "Base64 encoded binary content"),
                        "sandboxId", ToolDefinitions.property("string", "Optional existing sandbox id")),
                List.of("path"), Map.of("sandboxRequired", true, "mutatesFilesystem", true));
    }

    @Override
    public Mono<ToolExecutionResult> execute(ToolExecutionContext context, Map<String, Object> arguments) {
        SandboxRuntime runtime = sandboxRuntime.getIfAvailable();
        if (runtime == null) {
            return Mono.just(ToolExecutionResult.failure("Sandbox runtime is not available"));
        }
        return Mono.defer(() -> {
            String path = Args.requireString(arguments, "path");
            byte[] content = Args.bytes(arguments);
            return SandboxSupport.sandboxId(sandboxRuntime, context)
                    .flatMap(sandboxId -> runtime.writeFile(sandboxId, path, content))
                    .subscribeOn(Schedulers.boundedElastic())
                    .thenReturn(success(path, content.length));
        }).onErrorResume(error -> Mono.just(ToolExecutionResult.failure(
                error.getMessage() == null ? error.getClass().getSimpleName() : error.getMessage())));
    }

    private ToolExecutionResult success(String path, int bytes) {
        Map<String, Object> output = new LinkedHashMap<>();
        output.put("path", path);
        output.put("bytes", bytes);
        output.put("written", true);
        return new ToolExecutionResult(true, output, null, List.of(), Map.of("bytes", bytes), 0);
    }
}
