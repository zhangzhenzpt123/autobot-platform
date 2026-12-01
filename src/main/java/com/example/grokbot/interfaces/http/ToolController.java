package com.example.grokbot.interfaces.http;

import com.example.grokbot.common.security.TenantContext;
import com.example.grokbot.common.util.PageResult;
import com.example.grokbot.interfaces.http.dto.InvokeToolRequest;
import com.example.grokbot.tool.ToolInvoker;
import com.example.grokbot.tool.ToolRegistry;
import com.example.grokbot.tool.domain.ToolDefinition;
import com.example.grokbot.tool.domain.ToolExecutionContext;
import com.example.grokbot.tool.domain.ToolExecutionResult;
import com.example.grokbot.tool.domain.ToolInvocation;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Mono;

/** Tool registry API: list, inspect, invoke (admin) and enable/disable. */
@RestController
@RequestMapping("/v1/tools")
public class ToolController {

    private final ToolRegistry registry;
    private final ToolInvoker invoker;

    public ToolController(ToolRegistry registry, ToolInvoker invoker) {
        this.registry = registry;
        this.invoker = invoker;
    }

    @GetMapping
    public Mono<PageResult<ToolDefinition>> list(@RequestParam(required = false) String category) {
        return registry.list(new ToolRegistry.ToolQuery(category, null, null))
                .collectList().map(PageResult::of);
    }

    @GetMapping("/{toolId}")
    public Mono<ToolDefinition> get(@PathVariable String toolId) {
        return registry.get(toolId)
                .switchIfEmpty(Mono.error(new com.example.grokbot.common.error.NotFoundException("tool", toolId)));
    }

    @PostMapping("/{toolId}/invoke")
    public Mono<ToolExecutionResult> invoke(@PathVariable String toolId,
            @RequestBody InvokeToolRequest request) {
        return TenantContext.userId().flatMap(userId -> invoker.invoke(new ToolInvocation(toolId,
                request.arguments(), new ToolExecutionContext(userId, request.botId(), request.taskId(),
                        null, null, null, java.util.Map.of()), null)));
    }

    @PostMapping("/{toolId}/enabled")
    public Mono<ToolDefinition> setEnabled(@PathVariable String toolId, @RequestParam boolean enabled) {
        return registry.setEnabled(toolId, enabled);
    }
}
