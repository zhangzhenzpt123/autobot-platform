package com.example.grokbot.interfaces.http;

import com.example.grokbot.agent.domain.AgentRun;
import com.example.grokbot.agent.domain.AgentTask;
import com.example.grokbot.agent.repository.AgentRunRepository;
import com.example.grokbot.common.enums.TaskPriority;
import com.example.grokbot.common.enums.TaskStatus;
import com.example.grokbot.common.security.TenantContext;
import com.example.grokbot.common.util.PageResult;
import com.example.grokbot.event.PlatformEventService;
import com.example.grokbot.event.domain.PlatformEvent;
import com.example.grokbot.interfaces.http.dto.SubmitTaskRequest;
import com.example.grokbot.task.TaskExecutionContextFactory;
import com.example.grokbot.task.TaskService;
import com.example.grokbot.task.domain.SubmitTaskCommand;
import com.example.grokbot.task.domain.TaskQuery;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.http.MediaType;
import org.springframework.http.codec.ServerSentEvent;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

/** Task runtime API including the SSE event stream with Last-Event-ID replay. */
@RestController
@RequestMapping("/v1")
public class TaskController {

    private final TaskService taskService;
    private final AgentRunRepository runRepository;
    private final PlatformEventService events;
    private final TaskExecutionContextFactory contextFactory;

    public TaskController(TaskService taskService, AgentRunRepository runRepository,
            PlatformEventService events, TaskExecutionContextFactory contextFactory) {
        this.taskService = taskService;
        this.runRepository = runRepository;
        this.events = events;
        this.contextFactory = contextFactory;
    }

    @PostMapping("/bots/{botId}/tasks")
    public Mono<AgentTask> submit(@PathVariable String botId, @RequestBody SubmitTaskRequest request) {
        return TenantContext.userId().flatMap(userId -> {
            Map<String, Object> context = request.context() == null
                    ? new java.util.LinkedHashMap<>()
                    : new java.util.LinkedHashMap<>(request.context());
            if (!com.example.grokbot.common.util.Texts.isBlank(request.reasoningEffort())) {
                context.put("reasoningEffort",
                        com.example.grokbot.common.enums.ReasoningEffort
                                .parse(request.reasoningEffort()).id());
            }
            return taskService.submit(new SubmitTaskCommand(
                    userId,
                    botId,
                    request.conversationId(),
                    request.parentTaskId(),
                    request.goal(),
                    request.priority() == null ? TaskPriority.NORMAL
                            : TaskPriority.valueOf(request.priority().toUpperCase()),
                    request.framework(),
                    request.idempotencyKey(),
                    context));
        });
    }

    @GetMapping("/tasks")
    public Mono<PageResult<AgentTask>> list(@RequestParam(required = false) String botId,
            @RequestParam(required = false) String status,
            @RequestParam(defaultValue = "50") int limit,
            @RequestParam(defaultValue = "0") int offset) {
        return TenantContext.userId()
                .flatMap(userId -> taskService.list(new TaskQuery(userId, botId, null,
                        status == null ? null : TaskStatus.valueOf(status.toUpperCase()), limit, offset))
                        .map(PageResult::of));
    }

    @GetMapping("/tasks/{taskId}")
    public Mono<AgentTask> get(@PathVariable String taskId) {
        return TenantContext.userId().flatMap(userId -> taskService.get(userId, taskId));
    }

    @GetMapping("/tasks/{taskId}/children")
    public Mono<PageResult<AgentTask>> children(@PathVariable String taskId) {
        return TenantContext.userId()
                .flatMap(userId -> taskService.get(userId, taskId)
                        .then(taskService.children(taskId))
                        .map(PageResult::of));
    }

    @GetMapping("/tasks/{taskId}/runs")
    public Mono<PageResult<AgentRun>> runs(@PathVariable String taskId) {
        return TenantContext.userId()
                .flatMap(userId -> taskService.get(userId, taskId)
                        .thenMany(runRepository.findByTask(taskId))
                        .collectList()
                        .map(PageResult::of));
    }

    /**
     * Debug preview of the exact prompt context the next run would receive: assembled sections,
     * token metrics, summary/recent/memory/artifact/attachment counts. Read-only.
     */
    @GetMapping("/tasks/{taskId}/context")
    public Mono<Map<String, Object>> context(@PathVariable String taskId) {
        return TenantContext.userId()
                .flatMap(userId -> taskService.get(userId, taskId))
                .flatMap(task -> contextFactory.create(task, null, task.framework())
                        .map(context -> {
                            Map<String, Object> view = new LinkedHashMap<>();
                            view.put("taskId", taskId);
                            view.put("contextBlock",
                                    context.metadata().getOrDefault("contextBlock", ""));
                            view.put("contextMetrics",
                                    context.metadata().getOrDefault("contextMetrics", Map.of()));
                            return view;
                        }));
    }

    @PostMapping("/tasks/{taskId}/cancel")
    public Mono<AgentTask> cancel(@PathVariable String taskId) {
        return TenantContext.userId().flatMap(userId -> taskService.get(userId, taskId)
                .then(taskService.cancel(taskId)));
    }

    @PostMapping("/tasks/{taskId}/pause")
    public Mono<AgentTask> pause(@PathVariable String taskId) {
        return TenantContext.userId().flatMap(userId -> taskService.get(userId, taskId)
                .then(taskService.pause(taskId)));
    }

    @PostMapping("/tasks/{taskId}/resume")
    public Mono<AgentTask> resume(@PathVariable String taskId) {
        return TenantContext.userId().flatMap(userId -> taskService.get(userId, taskId)
                .then(taskService.resume(taskId)));
    }

    @PostMapping("/tasks/{taskId}/retry")
    public Mono<AgentTask> retry(@PathVariable String taskId) {
        return TenantContext.userId().flatMap(userId -> taskService.get(userId, taskId)
                .then(taskService.retry(taskId)));
    }

    @GetMapping(value = "/tasks/{taskId}/events", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public Flux<ServerSentEvent<PlatformEvent>> events(@PathVariable String taskId,
            @RequestHeader(name = "Last-Event-ID", required = false) String lastEventIdHeader,
            @RequestParam(name = "lastEventId", required = false) String lastEventIdParam) {
        String cursor = lastEventIdParam != null ? lastEventIdParam : lastEventIdHeader;
        return TenantContext.userId()
                .flatMap(userId -> taskService.get(userId, taskId))
                .flatMapMany(task -> events.streamTask(taskId, cursor))
                .map(event -> ServerSentEvent.<PlatformEvent>builder()
                        .id(String.valueOf(event.sequence()))
                        .event(event.eventType().name())
                        .data(event)
                        .build());
    }

    @GetMapping(value = "/users/me/events", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public Flux<ServerSentEvent<PlatformEvent>> userEvents(
            @RequestHeader(name = "Last-Event-ID", required = false) String lastEventId) {
        return TenantContext.userId()
                .flatMapMany(userId -> events.streamUser(userId, lastEventId))
                .map(event -> ServerSentEvent.<PlatformEvent>builder()
                        .id(String.valueOf(event.sequence()))
                        .event(event.eventType().name())
                        .data(event)
                        .build());
    }

    @GetMapping("/tasks/summary")
    public Mono<TaskSummary> summary() {
        return TenantContext.userId()
                .flatMap(userId -> Mono.zip(
                        taskService.count(userId, TaskStatus.RUNNING),
                        taskService.count(userId, TaskStatus.QUEUED),
                        taskService.count(userId, TaskStatus.WAITING_APPROVAL),
                        taskService.count(userId, TaskStatus.SUCCEEDED),
                        taskService.count(userId, TaskStatus.FAILED)))
                .map(tuple -> new TaskSummary(tuple.getT1(), tuple.getT2(), tuple.getT3(),
                        tuple.getT4(), tuple.getT5()));
    }

    /** Aggregated task counters. */
    public record TaskSummary(long running, long queued, long waitingApproval, long succeeded, long failed) {
    }
}