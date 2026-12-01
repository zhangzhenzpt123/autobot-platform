package com.example.grokbot.interfaces.http;

import com.example.grokbot.common.security.TenantContext;
import com.example.grokbot.common.util.PageResult;
import com.example.grokbot.interfaces.http.dto.CreateSandboxRequest;
import com.example.grokbot.interfaces.http.dto.RunCommandRequest;
import com.example.grokbot.sandbox.SandboxRuntime;
import com.example.grokbot.sandbox.domain.CommandRequest;
import com.example.grokbot.sandbox.domain.CommandResult;
import com.example.grokbot.sandbox.domain.SandboxCreateRequest;
import com.example.grokbot.sandbox.domain.SandboxInstance;
import java.time.Duration;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Mono;

/** Sandbox API: provision, list, execute commands, destroy. */
@RestController
@RequestMapping("/v1/sandboxes")
public class SandboxController {

    private final SandboxRuntime sandboxRuntime;

    public SandboxController(SandboxRuntime sandboxRuntime) {
        this.sandboxRuntime = sandboxRuntime;
    }

    @PostMapping
    public Mono<SandboxInstance> create(@RequestBody(required = false) CreateSandboxRequest request) {
        CreateSandboxRequest body = request == null ? new CreateSandboxRequest(null, java.util.Map.of()) : request;
        return TenantContext.userId().flatMap(userId -> sandboxRuntime.create(
                new SandboxCreateRequest(userId, body.botId(), sandboxRuntime.provider(), body.metadata())));
    }

    @GetMapping
    public Mono<PageResult<SandboxInstance>> list() {
        return TenantContext.userId()
                .flatMapMany(sandboxRuntime::list)
                .collectList().map(PageResult::of);
    }

    @GetMapping("/{sandboxId}")
    public Mono<SandboxInstance> get(@PathVariable String sandboxId) {
        return sandboxRuntime.get(sandboxId);
    }

    @PostMapping("/{sandboxId}/commands")
    public Mono<CommandResult> execute(@PathVariable String sandboxId,
            @RequestBody RunCommandRequest request) {
        Duration timeout = request.timeoutSeconds() == null ? Duration.ofSeconds(60)
                : Duration.ofSeconds(Long.parseLong(request.timeoutSeconds()));
        return sandboxRuntime.execute(sandboxId, new CommandRequest(request.command(),
                request.workingDirectory(), timeout, request.environment()));
    }

    @DeleteMapping("/{sandboxId}")
    public Mono<Void> destroy(@PathVariable String sandboxId) {
        return sandboxRuntime.destroy(sandboxId);
    }
}
