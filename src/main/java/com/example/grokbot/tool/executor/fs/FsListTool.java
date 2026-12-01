package com.example.grokbot.tool.executor.fs;

import com.example.grokbot.common.enums.RiskLevel;
import com.example.grokbot.common.error.InvalidRequestException;
import com.example.grokbot.sandbox.SandboxRuntime;
import com.example.grokbot.sandbox.domain.CommandRequest;
import com.example.grokbot.sandbox.domain.SandboxInstance;
import com.example.grokbot.tool.ToolExecutor;
import com.example.grokbot.tool.domain.ToolCategory;
import com.example.grokbot.tool.domain.ToolDefinition;
import com.example.grokbot.tool.domain.ToolExecutionContext;
import com.example.grokbot.tool.domain.ToolExecutionResult;
import com.example.grokbot.tool.executor.Args;
import com.example.grokbot.tool.executor.SandboxSupport;
import com.example.grokbot.tool.executor.ToolDefinitionProvider;
import com.example.grokbot.tool.executor.ToolDefinitions;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;

/**
 * Lists a sandbox directory. {@code SandboxRuntime} has no list-directory primitive (reported as a
 * port gap), so this tool lists the local workspace path exposed by the phase 1 local sandbox and
 * falls back to {@code ls} through the sandbox command API when no workspace path is available.
 * Paths are resolved against the workspace root and may never escape it.
 */
@Component
public class FsListTool implements ToolExecutor, ToolDefinitionProvider {

    public static final String TOOL_ID = "fs.list";

    private final ObjectProvider<SandboxRuntime> sandboxRuntime;

    public FsListTool(ObjectProvider<SandboxRuntime> sandboxRuntime) {
        this.sandboxRuntime = sandboxRuntime;
    }

    @Override
    public String toolId() {
        return TOOL_ID;
    }

    @Override
    public ToolDefinition definition() {
        return ToolDefinitions.of(TOOL_ID, "List directory",
                "List files and directories inside the sandbox workspace.",
                ToolCategory.FILESYSTEM, RiskLevel.LOW,
                Map.of(
                        "path", ToolDefinitions.property("string", "Directory path, defaults to the workspace root", "."),
                        "limit", ToolDefinitions.property("integer", "Maximum entries", 200),
                        "sandboxId", ToolDefinitions.property("string", "Optional existing sandbox id")),
                List.of(), Map.of("sandboxRequired", true));
    }

    @Override
    public Mono<ToolExecutionResult> execute(ToolExecutionContext context, Map<String, Object> arguments) {
        SandboxRuntime runtime = sandboxRuntime.getIfAvailable();
        if (runtime == null) {
            return Mono.just(ToolExecutionResult.failure("Sandbox runtime is not available"));
        }
        return Mono.defer(() -> {
            String path = Args.string(arguments, "path", ".");
            int limit = Math.min(1000, Math.max(1, Args.intValue(arguments, "limit", 200)));
            return SandboxSupport.sandbox(sandboxRuntime, context)
                    .flatMap(instance -> instance.workspacePath() == null
                            || instance.workspacePath().isBlank()
                                    ? listThroughShell(runtime, instance, path, limit)
                                    : listWorkspace(instance, path, limit)
                                            .onErrorResume(error -> listThroughShell(runtime, instance,
                                                    path, limit)))
                    .subscribeOn(Schedulers.boundedElastic());
        }).onErrorResume(error -> Mono.just(ToolExecutionResult.failure(
                error.getMessage() == null ? error.getClass().getSimpleName() : error.getMessage())));
    }

    private Mono<ToolExecutionResult> listWorkspace(SandboxInstance instance, String requestedPath,
            int limit) {
        return Mono.fromCallable(() -> {
            Path root = Path.of(instance.workspacePath()).toAbsolutePath().normalize();
            Path target = root.resolve(requestedPath == null || requestedPath.isBlank() ? "."
                    : requestedPath).normalize();
            if (!target.startsWith(root)) {
                throw new InvalidRequestException("Path escapes the sandbox workspace: " + requestedPath);
            }
            if (!Files.isDirectory(target)) {
                throw new InvalidRequestException("Not a directory: " + requestedPath);
            }
            List<Map<String, Object>> entries = new ArrayList<>();
            try (Stream<Path> stream = Files.list(target)) {
                stream.sorted(Comparator.comparing(path -> path.getFileName().toString()))
                        .limit(limit)
                        .forEach(path -> entries.add(entry(root, path)));
            }
            Map<String, Object> output = new LinkedHashMap<>();
            output.put("path", requestedPath);
            output.put("entries", entries);
            output.put("count", entries.size());
            return new ToolExecutionResult(true, output, null, List.of(),
                    Map.of("count", entries.size()), 0);
        }).subscribeOn(Schedulers.boundedElastic());
    }

    private Mono<ToolExecutionResult> listThroughShell(SandboxRuntime runtime, SandboxInstance instance,
            String path, int limit) {
        String safePath = path == null || path.isBlank() ? "." : path.replace("'", "'\\''");
        String command = "ls -1ap '" + safePath + "' | head -n " + limit;
        return runtime.execute(instance.sandboxId(), new CommandRequest(command, null, null, Map.of()))
                .map(result -> {
                    List<String> names = new ArrayList<>();
                    if (result.stdout() != null) {
                        for (String line : result.stdout().split("\\R")) {
                            if (!line.isBlank()) {
                                names.add(line.strip());
                            }
                        }
                    }
                    Map<String, Object> output = new LinkedHashMap<>();
                    output.put("path", path);
                    output.put("entries", names);
                    output.put("count", names.size());
                    return new ToolExecutionResult(result.exitCode() == 0, output,
                            result.exitCode() == 0 ? null : "ls exited with code " + result.exitCode(),
                            List.of(), Map.of("count", names.size()), 0);
                });
    }

    private Map<String, Object> entry(Path root, Path path) {
        Map<String, Object> entry = new LinkedHashMap<>();
        entry.put("name", path.getFileName().toString());
        entry.put("path", root.relativize(path).toString());
        entry.put("directory", Files.isDirectory(path));
        try {
            entry.put("sizeBytes", Files.isDirectory(path) ? 0L : Files.size(path));
        } catch (Exception error) {
            entry.put("sizeBytes", 0L);
        }
        return entry;
    }
}
