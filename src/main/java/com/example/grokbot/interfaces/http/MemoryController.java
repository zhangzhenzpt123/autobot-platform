package com.example.grokbot.interfaces.http;

import com.example.grokbot.common.enums.MemoryLayer;
import com.example.grokbot.common.enums.MemoryType;
import com.example.grokbot.common.security.TenantContext;
import com.example.grokbot.common.util.PageResult;
import com.example.grokbot.interfaces.http.dto.RememberRequest;
import com.example.grokbot.memory.MemoryService;
import com.example.grokbot.memory.domain.AgentMemory;
import com.example.grokbot.memory.domain.MemoryQuery;
import com.example.grokbot.memory.domain.MemoryScope;
import com.example.grokbot.memory.domain.MemoryWriteCommand;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Mono;

/** Memory engine API: recall, remember, forget. */
@RestController
@RequestMapping("/v1/memories")
public class MemoryController {

    private final MemoryService memoryService;

    public MemoryController(MemoryService memoryService) {
        this.memoryService = memoryService;
    }

    @GetMapping
    public Mono<PageResult<AgentMemory>> recall(@RequestParam String botId,
            @RequestParam(required = false) String text,
            @RequestParam(defaultValue = "10") int limit) {
        return TenantContext.userId()
                .flatMap(userId -> memoryService.recall(new MemoryQuery(userId, botId, null, null,
                        text == null ? "" : text, null, null, 0.0, limit, 4000)))
                .map(PageResult::of);
    }

    @PostMapping
    public Mono<Void> remember(@RequestBody RememberRequest request) {
        return TenantContext.userId().flatMap(userId -> memoryService.remember(new MemoryWriteCommand(
                userId, request.botId(), request.projectId(), request.conversationId(), null,
                request.type() == null ? MemoryType.FACT : MemoryType.valueOf(request.type().toUpperCase()),
                request.layer() == null ? MemoryLayer.SEMANTIC : MemoryLayer.valueOf(request.layer().toUpperCase()),
                request.content(), request.summary(), request.tags(), request.metadata(),
                request.importance() == null ? 0.5 : request.importance(), "api")));
    }

    @DeleteMapping
    public Mono<Void> forget(@RequestParam(required = false) String botId,
            @RequestParam(required = false) String projectId) {
        return TenantContext.userId()
                .flatMap(userId -> memoryService.forgetByScope(new MemoryScope(userId, botId, projectId)));
    }

    /** Management listing: includes expired items so operators can audit/forget them. */
    @GetMapping("/all")
    public Mono<PageResult<AgentMemory>> list(@RequestParam String botId,
            @RequestParam(defaultValue = "50") int limit,
            @RequestParam(defaultValue = "0") int offset) {
        return TenantContext.userId()
                .flatMap(userId -> memoryService.list(userId, botId, limit, offset))
                .map(PageResult::of);
    }

    @GetMapping("/{memoryId}")
    public Mono<AgentMemory> get(@PathVariable String memoryId) {
        return TenantContext.userId().flatMap(userId -> memoryService.get(userId, memoryId));
    }

    @DeleteMapping("/{memoryId}")
    public Mono<Void> forgetOne(@PathVariable String memoryId) {
        return TenantContext.userId().flatMap(userId -> memoryService.forgetById(userId, memoryId));
    }

    /** Pins a memory so recall never drops it, even below the importance threshold. */
    @PostMapping("/{memoryId}/pin")
    public Mono<AgentMemory> pin(@PathVariable String memoryId,
            @RequestParam(defaultValue = "true") boolean pinned) {
        return TenantContext.userId()
                .flatMap(userId -> memoryService.setPinned(userId, memoryId, pinned));
    }
}
