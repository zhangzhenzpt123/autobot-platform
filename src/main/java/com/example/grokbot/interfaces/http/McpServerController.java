package com.example.grokbot.interfaces.http;

import com.example.grokbot.common.util.PageResult;
import com.example.grokbot.interfaces.http.dto.InstallMcpServerRequest;
import com.example.grokbot.tool.mcp.InstalledMcpServer;
import com.example.grokbot.tool.mcp.McpServerService;
import java.util.List;
import java.util.Map;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Mono;

/**
 * MCP server installation API.
 *
 * <p>Installed servers are persisted, connected and their tools appear in {@code GET /v1/tools}
 * where the normal policy, approval and audit pipeline applies. SSE servers are accepted by
 * default; stdio servers require {@code grokbot.tool.mcp.allow-stdio-install=true}.
 */
@RestController
@RequestMapping("/v1/mcp/servers")
public class McpServerController {

    private final McpServerService service;

    public McpServerController(McpServerService service) {
        this.service = service;
    }

    @GetMapping
    public Mono<PageResult<InstalledMcpServer>> list() {
        return Mono.just(PageResult.of(service.list()));
    }

    @PostMapping
    public Mono<InstalledMcpServer> install(@RequestBody InstallMcpServerRequest request) {
        return Mono.justOrEmpty(request)
                .switchIfEmpty(Mono.error(new com.example.grokbot.common.error
                        .InvalidRequestException("MCP install request is required")))
                .flatMap(body -> service.install(body.toCommand()));
    }

    @PostMapping("/{serverId}/sync")
    public Mono<InstalledMcpServer> sync(@PathVariable String serverId) {
        return service.sync(serverId);
    }

    @DeleteMapping("/{serverId}")
    public Mono<Map<String, Object>> remove(@PathVariable String serverId) {
        return service.remove(serverId).thenReturn(Map.of("serverId", serverId, "deleted", true));
    }
}
