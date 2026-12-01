package com.example.grokbot.tool.executor;

import com.example.grokbot.common.error.RuntimeExecutionException;
import com.example.grokbot.sandbox.SandboxRuntime;
import com.example.grokbot.sandbox.domain.SandboxCreateRequest;
import com.example.grokbot.sandbox.domain.SandboxInstance;
import com.example.grokbot.tool.domain.ToolExecutionContext;
import java.util.Map;
import org.springframework.beans.factory.ObjectProvider;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;

/**
 * Resolves (and lazily creates) the sandbox used by filesystem/shell/browser tools. Sandbox
 * creation is blocking for the local/remote providers, so it always runs on the bounded elastic
 * scheduler. The tool runtime never touches the host filesystem directly.
 */
public final class SandboxSupport {

    private SandboxSupport() {
    }

    public static SandboxRuntime runtime(ObjectProvider<SandboxRuntime> provider) {
        SandboxRuntime runtime = provider == null ? null : provider.getIfAvailable();
        if (runtime == null) {
            throw new RuntimeExecutionException("Sandbox runtime is not available");
        }
        return runtime;
    }

    public static Mono<String> sandboxId(ObjectProvider<SandboxRuntime> provider,
            ToolExecutionContext context) {
        return sandbox(provider, context).map(SandboxInstance::sandboxId);
    }

    public static Mono<SandboxInstance> sandbox(ObjectProvider<SandboxRuntime> provider,
            ToolExecutionContext context) {
        return Mono.defer(() -> {
            SandboxRuntime runtime = runtime(provider);
            if (context == null || context.userId() == null || context.userId().isBlank()) {
                return Mono.error(new RuntimeExecutionException(
                        "Tenant context is required to resolve a sandbox"));
            }
            if (context.sandboxId() != null && !context.sandboxId().isBlank()) {
                return runtime.get(context.sandboxId())
                        .switchIfEmpty(Mono.error(new RuntimeExecutionException(
                                "Sandbox not found: " + context.sandboxId())));
            }
            // Reuse the tenant's default sandbox across tool calls. Without this flag every
            // fs.read/fs.write/shell call would provision a fresh workspace and lose prior files.
            return runtime.create(new SandboxCreateRequest(context.userId(), context.botId(), null,
                    Map.of("createdBy", "tool-runtime", "default", true)));
        }).subscribeOn(Schedulers.boundedElastic());
    }
}
