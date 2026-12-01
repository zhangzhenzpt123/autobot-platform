package com.example.grokbot.interfaces.http;

import com.example.grokbot.common.security.TenantContext;
import com.example.grokbot.common.util.PageResult;
import com.example.grokbot.deliverable.ensemble.EnsembleRun;
import com.example.grokbot.deliverable.ensemble.EnsembleService;
import com.example.grokbot.interfaces.http.dto.CreateEnsembleRequest;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Mono;

/** Multi-bot collaboration API: start a parallel/serial run and fetch aggregated progress. */
@RestController
@RequestMapping("/v1/ensembles")
public class EnsembleController {

    private final EnsembleService ensembleService;

    public EnsembleController(EnsembleService ensembleService) {
        this.ensembleService = ensembleService;
    }

    @PostMapping
    public Mono<EnsembleRun> start(@RequestBody CreateEnsembleRequest request) {
        return TenantContext.userId().flatMap(userId ->
                ensembleService.start(userId, request.toCommand()));
    }

    @GetMapping("/{ensembleId}")
    public Mono<EnsembleRun> get(@PathVariable String ensembleId) {
        return TenantContext.userId().flatMap(userId ->
                ensembleService.get(userId, ensembleId));
    }

    @GetMapping
    public Mono<PageResult<EnsembleRun>> list(@RequestParam(defaultValue = "20") int limit) {
        return TenantContext.userId().flatMap(userId ->
                ensembleService.list(userId, limit).map(PageResult::of));
    }
}
