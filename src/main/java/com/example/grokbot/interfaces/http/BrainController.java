package com.example.grokbot.interfaces.http;

import com.example.grokbot.brain.BrainRunView;
import com.example.grokbot.brain.BrainService;
import com.example.grokbot.common.security.TenantContext;
import com.example.grokbot.common.util.PageResult;
import com.example.grokbot.interfaces.http.dto.CreateBrainRunRequest;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Mono;

/**
 * Brain Bot API: the default coordinator used when no specific deliverable bot is selected. It
 * decomposes the request, routes/dispatches the right bots, and aggregates the final deliverable.
 */
@RestController
@RequestMapping("/v1/brain/runs")
public class BrainController {

    private final BrainService brainService;

    public BrainController(BrainService brainService) {
        this.brainService = brainService;
    }

    @PostMapping
    public Mono<BrainRunView> start(@RequestBody CreateBrainRunRequest request) {
        return TenantContext.userId().flatMap(userId ->
                brainService.start(userId, request.toCommand()));
    }

    @GetMapping("/{brainRunId}")
    public Mono<BrainRunView> get(@PathVariable String brainRunId) {
        return TenantContext.userId().flatMap(userId ->
                brainService.get(userId, brainRunId));
    }

    @GetMapping
    public Mono<PageResult<BrainRunView>> list(@RequestParam(defaultValue = "20") int limit) {
        return TenantContext.userId().flatMap(userId ->
                brainService.list(userId, limit).map(PageResult::of));
    }
}
