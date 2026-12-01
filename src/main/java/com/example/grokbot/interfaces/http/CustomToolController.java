package com.example.grokbot.interfaces.http;

import com.example.grokbot.common.util.PageResult;
import com.example.grokbot.interfaces.http.dto.InstallCustomToolRequest;
import com.example.grokbot.tool.custom.CustomToolDefinition;
import com.example.grokbot.tool.custom.CustomToolService;
import java.util.Map;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;

/**
 * Custom HTTP tool management API. Tools are registered into the regular catalog (category CUSTOM)
 * and therefore inherit policy, approval and audit behaviour.
 */
@RestController
@RequestMapping("/v1/tools/custom")
public class CustomToolController {

    private final CustomToolService service;

    public CustomToolController(CustomToolService service) {
        this.service = service;
    }

    @GetMapping
    public Mono<PageResult<CustomToolDefinition>> list() {
        return Mono.just(PageResult.of(service.list()));
    }

    @PostMapping
    public Mono<CustomToolDefinition> install(@RequestBody InstallCustomToolRequest request) {
        return Mono.justOrEmpty(request)
                .switchIfEmpty(Mono.error(new com.example.grokbot.common.error
                        .InvalidRequestException("Custom tool request is required")))
                .flatMap(body -> Mono.fromCallable(() -> service.install(body.toCommand()))
                        .subscribeOn(Schedulers.boundedElastic()));
    }

    @PutMapping("/{toolId}")
    public Mono<CustomToolDefinition> update(@PathVariable String toolId,
            @RequestBody InstallCustomToolRequest request) {
        return Mono.justOrEmpty(request)
                .switchIfEmpty(Mono.error(new com.example.grokbot.common.error
                        .InvalidRequestException("Custom tool request is required")))
                .flatMap(body -> Mono.fromCallable(() -> service.update(toolId, body.toCommand()))
                        .subscribeOn(Schedulers.boundedElastic()));
    }

    @PostMapping("/{toolId}/enabled")
    public Mono<CustomToolDefinition> enabled(@PathVariable String toolId,
            @RequestParam(defaultValue = "true") boolean enabled) {
        return Mono.fromCallable(() -> service.setEnabled(toolId, enabled))
                .subscribeOn(Schedulers.boundedElastic());
    }

    @DeleteMapping("/{toolId}")
    public Mono<Map<String, Object>> remove(@PathVariable String toolId) {
        return Mono.fromCallable(() -> {
                    service.remove(toolId);
                    Map<String, Object> result = new java.util.LinkedHashMap<>();
                    result.put("toolId", toolId);
                    result.put("deleted", true);
                    return result;
                }).subscribeOn(Schedulers.boundedElastic());
    }
}
