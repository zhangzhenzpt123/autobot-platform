package com.example.grokbot.interfaces.http;

import com.example.grokbot.common.enums.TriggerType;
import com.example.grokbot.common.security.TenantContext;
import com.example.grokbot.common.util.PageResult;
import com.example.grokbot.interfaces.http.dto.CreateRoutineRequest;
import com.example.grokbot.routine.RoutineService;
import com.example.grokbot.routine.domain.RoutineDefinition;
import com.example.grokbot.routine.domain.RoutineRun;
import java.util.Map;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Mono;

/** Routine engine API (CRUD, pause/resume, manual and webhook triggers). */
@RestController
@RequestMapping("/v1/routines")
public class RoutineController {

    private final RoutineService routineService;

    public RoutineController(RoutineService routineService) {
        this.routineService = routineService;
    }

    @PostMapping
    public Mono<RoutineDefinition> create(@RequestBody CreateRoutineRequest request) {
        TriggerType triggerType = TriggerType.valueOf(request.triggerType().toUpperCase());
        return TenantContext.userId().flatMap(userId -> routineService.create(userId,
                new RoutineService.CreateRoutineCommand(request.name(), request.botId(), request.skillId(),
                        triggerType, request.triggerExpression(), request.timezone(), request.input(),
                        request.enabled() == null || request.enabled(), request.approvalPolicy())));
    }

    @GetMapping
    public Mono<PageResult<RoutineDefinition>> list(@RequestParam(defaultValue = "50") int limit,
            @RequestParam(defaultValue = "0") int offset) {
        return TenantContext.userId()
                .flatMap(userId -> routineService.list(userId, limit, offset).map(PageResult::of));
    }

    @PutMapping("/{routineId}")
    public Mono<RoutineDefinition> update(@PathVariable String routineId,
            @RequestBody CreateRoutineRequest request) {
        TriggerType triggerType = request.triggerType() == null ? null
                : TriggerType.valueOf(request.triggerType().toUpperCase());
        RoutineDefinition patch = new RoutineDefinition(null, null, request.botId(),
                request.name(), request.skillId(), triggerType, request.triggerExpression(),
                request.timezone(), request.input(),
                request.enabled() == null || request.enabled(),
                request.approvalPolicy(), null, null, null, null, null);
        return TenantContext.userId().flatMap(userId -> routineService.update(userId, routineId,
                patch));
    }

    @GetMapping("/{routineId}")
    public Mono<RoutineDefinition> get(@PathVariable String routineId) {
        return TenantContext.userId().flatMap(userId -> routineService.get(userId, routineId));
    }

    @PostMapping("/{routineId}/pause")
    public Mono<RoutineDefinition> pause(@PathVariable String routineId) {
        return TenantContext.userId().flatMap(userId -> routineService.pause(userId, routineId));
    }

    @PostMapping("/{routineId}/resume")
    public Mono<RoutineDefinition> resume(@PathVariable String routineId) {
        return TenantContext.userId().flatMap(userId -> routineService.resume(userId, routineId));
    }

    @PostMapping("/{routineId}/trigger")
    public Mono<RoutineRun> trigger(@PathVariable String routineId) {
        return TenantContext.userId().flatMap(userId -> routineService.trigger(userId, routineId));
    }

    @GetMapping("/{routineId}/runs")
    public Mono<PageResult<RoutineRun>> runs(@PathVariable String routineId,
            @RequestParam(defaultValue = "50") int limit) {
        return TenantContext.userId()
                .flatMap(userId -> routineService.runs(userId, routineId, limit).map(PageResult::of));
    }

    @DeleteMapping("/{routineId}")
    public Mono<Void> delete(@PathVariable String routineId) {
        return TenantContext.userId().flatMap(userId -> routineService.delete(userId, routineId));
    }

    /** Inbound webhook trigger. The token is the routine trigger expression (or an explicit header). */
    @PostMapping("/webhooks/{routineId}")
    public Mono<RoutineRun> webhook(@PathVariable String routineId,
            @RequestHeader(name = "X-Routine-Token", required = false) String token,
            @RequestBody(required = false) Map<String, Object> payload) {
        return routineService.triggerWebhook(routineId, token, payload == null ? Map.of() : payload);
    }
}
