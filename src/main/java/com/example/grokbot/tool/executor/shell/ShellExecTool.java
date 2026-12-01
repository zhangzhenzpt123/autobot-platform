package com.example.grokbot.tool.executor.shell;

import com.example.grokbot.common.enums.RiskLevel;
import com.example.grokbot.sandbox.SandboxRuntime;
import com.example.grokbot.sandbox.domain.CommandRequest;
import com.example.grokbot.sandbox.domain.CommandResult;
import com.example.grokbot.tool.ToolExecutor;
import com.example.grokbot.tool.domain.ToolCategory;
import com.example.grokbot.tool.domain.ToolDefinition;
import com.example.grokbot.tool.domain.ToolExecutionContext;
import com.example.grokbot.tool.domain.ToolExecutionResult;
import com.example.grokbot.tool.executor.Args;
import com.example.grokbot.tool.executor.SandboxSupport;
import com.example.grokbot.tool.executor.ToolDefinitionProvider;
import com.example.grokbot.tool.executor.ToolDefinitions;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;

/**
 * Runs a shell command inside the tenant sandbox (never on the host). Risk HIGH: the policy engine
 * must approve destructive commands. The sandbox is created lazily when the invocation has no
 * sandbox id.
 */
@Component
public class ShellExecTool implements ToolExecutor, ToolDefinitionProvider {

    public static final String TOOL_ID = "shell.exec";

    private final ObjectProvider<SandboxRuntime> sandboxRuntime;

    public ShellExecTool(ObjectProvider<SandboxRuntime> sandboxRuntime) {
        this.sandboxRuntime = sandboxRuntime;
    }

    @Override
    public String toolId() {
        return TOOL_ID;
    }

    @Override
    public ToolDefinition definition() {
        return ToolDefinitions.of(TOOL_ID, "Shell execute",
                "Execute a shell command inside the isolated user sandbox.",
                ToolCategory.SHELL, RiskLevel.HIGH,
                Map.of(
                        "command", ToolDefinitions.property("string", "Shell command to execute"),
                        "workingDirectory", ToolDefinitions.property("string", "Optional working directory"),
                        "timeoutSeconds", ToolDefinitions.property("integer", "Command timeout in seconds", 60)),
                List.of("command"), Map.of("sandboxRequired", true));
    }

    @Override
    public Mono<ToolExecutionResult> execute(ToolExecutionContext context, Map<String, Object> arguments) {
        SandboxRuntime runtime = sandboxRuntime.getIfAvailable();
        if (runtime == null) {
            return Mono.just(ToolExecutionResult.failure("Sandbox runtime is not available"));
        }
        return Mono.defer(() -> {
            String command = Args.requireString(arguments, "command");
            String workingDirectory = Args.string(arguments, "workingDirectory", null);
            int timeoutSeconds = Math.min(600, Math.max(1, Args.intValue(arguments, "timeoutSeconds", 60)));
            CommandRequest request = new CommandRequest(command, workingDirectory,
                    Duration.ofSeconds(timeoutSeconds), Map.of());
            return SandboxSupport.sandboxId(sandboxRuntime, context)
                    .flatMap(sandboxId -> runtime.execute(sandboxId, request))
                    .subscribeOn(Schedulers.boundedElastic())
                    .map(this::toResult);
        }).onErrorResume(error -> Mono.just(ToolExecutionResult.failure(message(error))));
    }

    private ToolExecutionResult toResult(CommandResult result) {
        Map<String, Object> output = new LinkedHashMap<>();
        output.put("exitCode", result.exitCode());
        output.put("stdout", result.stdout());
        output.put("stderr", result.stderr());
        output.put("timedOut", result.timedOut());
        output.put("durationMs", result.duration() == null ? 0 : result.duration().toMillis());
        boolean success = result.exitCode() == 0 && !result.timedOut();
        Map<String, Object> metadata = Map.of("exitCode", result.exitCode(), "timedOut", result.timedOut());
        return new ToolExecutionResult(success, output,
                success ? null : result.timedOut() ? "Command timed out"
                        : "Command exited with code " + result.exitCode(),
                List.of(), metadata, 0);
    }

    private static String message(Throwable error) {
        return error.getMessage() == null || error.getMessage().isBlank()
                ? error.getClass().getSimpleName() : error.getMessage();
    }
}
