package com.example.grokbot.task;

import com.example.grokbot.agent.domain.AgentExecutionContext;
import com.example.grokbot.agent.domain.AgentResumeCommand;
import com.example.grokbot.agent.domain.AgentRunResult;
import com.example.grokbot.agent.domain.AgentRuntimeEvent;
import com.example.grokbot.agent.domain.AgentTask;
import com.example.grokbot.agent.runtime.AgentFrameworkNames;
import com.example.grokbot.agent.runtime.AgentRuntime;
import com.example.grokbot.agent.runtime.AgentRuntimeRegistry;
import com.example.grokbot.common.enums.PlatformEventType;
import com.example.grokbot.common.enums.RunStatus;
import com.example.grokbot.common.enums.TaskPriority;
import com.example.grokbot.common.enums.TaskStatus;
import com.example.grokbot.common.error.NotFoundException;
import com.example.grokbot.common.util.Ids;
import com.example.grokbot.event.PlatformEventService;
import com.example.grokbot.event.domain.PlatformEvent;
import com.example.grokbot.infrastructure.config.AutoBotProperties;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Function;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

/** Shared deterministic fakes for the task runtime unit tests (no Spring context, no network). */
final class TaskTestFixtures {

    static final Instant NOW = Instant.parse("2026-01-01T00:00:00Z");
    static final Clock CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);

    private TaskTestFixtures() {
    }

    static AutoBotProperties properties(int maxAttempts, Duration backoff, Duration runTimeout,
            boolean queueEnabled, int maxConcurrentRuns) {
        AutoBotProperties properties = new AutoBotProperties();
        properties.getTask().setMaxAttempts(maxAttempts);
        properties.getTask().setRetryBackoff(backoff);
        properties.getTask().setQueueEnabled(queueEnabled);
        properties.getTask().setPollInterval(Duration.ofMillis(10));
        properties.getTask().setLeaseDuration(Duration.ofMinutes(2));
        properties.getTask().setHeartbeatInterval(Duration.ofSeconds(20));
        properties.getAgent().setRunTimeout(runTimeout);
        properties.getAgent().setMaxConcurrentRuns(maxConcurrentRuns);
        properties.getAgent().setFramework(AgentFrameworkNames.DETERMINISTIC);
        return properties;
    }

    static AgentTask task(String taskId, String userId, TaskStatus status) {
        return task(taskId, userId, null, status, 0, 3, "goal-1");
    }

    static AgentTask task(String taskId, String userId, TaskStatus status, int attempts,
            int maxAttempts) {
        return task(taskId, userId, null, status, attempts, maxAttempts, "goal-1");
    }

    static AgentTask task(String taskId, String userId, String parentTaskId, TaskStatus status,
            int attempts, int maxAttempts, String goal) {
        return new AgentTask(taskId, parentTaskId, userId, "bot-1", null, null, goal, status,
                TaskPriority.NORMAL, Map.of(), null, null, attempts, maxAttempts, null, null, null,
                AgentFrameworkNames.DETERMINISTIC, NOW, NOW, null, null);
    }

    static final class FakeEventService implements PlatformEventService {

        private final List<PlatformEvent> events = new CopyOnWriteArrayList<>();
        private final AtomicLong sequence = new AtomicLong();

        @Override
        public Mono<PlatformEvent> publish(PlatformEvent event) {
            PlatformEvent stored = event.withSequence(sequence.incrementAndGet());
            events.add(stored);
            return Mono.just(stored);
        }

        @Override
        public Mono<PlatformEvent> emit(String userId, String botId, String taskId, String runId,
                String agentId, String parentAgentId, PlatformEventType type,
                Map<String, Object> payload) {
            return Mono.defer(() -> publish(new PlatformEvent(Ids.eventId(), 0L, userId, botId,
                    taskId, runId, agentId, parentAgentId, type, payload, NOW)));
        }

        @Override
        public Flux<PlatformEvent> streamTask(String taskId, String lastEventId) {
            return Flux.empty();
        }

        @Override
        public Flux<PlatformEvent> streamUser(String userId, String lastEventId) {
            return Flux.empty();
        }

        List<PlatformEvent> events() {
            return List.copyOf(events);
        }

        List<PlatformEvent> events(PlatformEventType type) {
            return events.stream().filter(event -> event.eventType() == type).toList();
        }

        PlatformEvent last(PlatformEventType type) {
            List<PlatformEvent> matching = events(type);
            return matching.isEmpty() ? null : matching.get(matching.size() - 1);
        }

        List<PlatformEventType> types() {
            return events.stream().map(PlatformEvent::eventType).toList();
        }

        void clear() {
            events.clear();
        }
    }

    static final class FakeAgentRuntime implements AgentRuntime {

        private final String framework;
        private final Function<AgentExecutionContext, Flux<AgentRuntimeEvent>> behavior;
        private final AtomicInteger calls = new AtomicInteger();
        private final List<String> cancelled = new CopyOnWriteArrayList<>();
        private final List<String> paused = new CopyOnWriteArrayList<>();

        FakeAgentRuntime(String framework,
                Function<AgentExecutionContext, Flux<AgentRuntimeEvent>> behavior) {
            this.framework = framework;
            this.behavior = behavior;
        }

        @Override
        public String framework() {
            return framework;
        }

        @Override
        public Mono<AgentRunResult> execute(AgentExecutionContext context) {
            return stream(context).collectList()
                    .map(events -> new AgentRunResult(context.runId(), context.taskId(),
                            RunStatus.COMPLETED, "ok", null, framework, Map.of(), NOW));
        }

        @Override
        public Flux<AgentRuntimeEvent> stream(AgentExecutionContext context) {
            calls.incrementAndGet();
            return Flux.defer(() -> behavior.apply(context));
        }

        @Override
        public Mono<Void> cancel(String runId) {
            cancelled.add(runId);
            return Mono.empty();
        }

        @Override
        public Mono<Void> resume(String runId, AgentResumeCommand command) {
            return Mono.empty();
        }

        int calls() {
            return calls.get();
        }

        List<String> cancelledRuns() {
            return List.copyOf(cancelled);
        }
    }

    static final class FakeRegistry implements AgentRuntimeRegistry {

        private final Map<String, AgentRuntime> runtimes = new LinkedHashMap<>();
        private final String defaultFramework;

        FakeRegistry(AgentRuntime runtime) {
            this(runtime.framework(), runtime);
        }

        FakeRegistry(String defaultFramework, AgentRuntime runtime) {
            this.defaultFramework = defaultFramework;
            runtimes.put(runtime.framework(), runtime);
        }

        @Override
        public AgentRuntime get(String framework) {
            return find(framework).orElseThrow(() -> new NotFoundException("agent-runtime", framework));
        }

        @Override
        public Optional<AgentRuntime> find(String framework) {
            return Optional.ofNullable(runtimes.get(framework));
        }

        @Override
        public AgentRuntime defaultRuntime() {
            return runtimes.get(defaultFramework);
        }

        @Override
        public List<String> frameworks() {
            return List.copyOf(runtimes.keySet());
        }
    }

    static final class RecordingDispatcher implements TaskDispatcher {

        private final List<String> dispatched = new CopyOnWriteArrayList<>();
        private final List<String> retried = new CopyOnWriteArrayList<>();
        private final List<String> cancelled = new CopyOnWriteArrayList<>();
        private final List<String> paused = new CopyOnWriteArrayList<>();

        @Override
        public Mono<Void> dispatch(String taskId) {
            dispatched.add(taskId);
            return Mono.empty();
        }

        @Override
        public Mono<Void> retry(String taskId) {
            retried.add(taskId);
            return Mono.empty();
        }

        @Override
        public Mono<Void> cancel(String taskId) {
            cancelled.add(taskId);
            return Mono.empty();
        }

        @Override
        public Mono<Void> pause(String taskId) {
            paused.add(taskId);
            return Mono.empty();
        }

        List<String> paused() {
            return List.copyOf(paused);
        }

        List<String> dispatched() {
            return List.copyOf(dispatched);
        }

        List<String> cancelled() {
            return List.copyOf(cancelled);
        }
    }

    static final class NoopTaskService implements TaskService {

        private final List<String> childCompleted = new ArrayList<>();

        @Override
        public Mono<AgentTask> submit(com.example.grokbot.task.domain.SubmitTaskCommand command) {
            return Mono.empty();
        }

        @Override
        public Mono<AgentTask> get(String taskId) {
            return Mono.empty();
        }

        @Override
        public Mono<AgentTask> get(String userId, String taskId) {
            return Mono.empty();
        }

        @Override
        public Mono<List<AgentTask>> list(com.example.grokbot.task.domain.TaskQuery query) {
            return Mono.just(List.of());
        }

        @Override
        public Mono<AgentTask> cancel(String taskId) {
            return Mono.empty();
        }

        @Override
        public Mono<AgentTask> pause(String taskId) {
            return Mono.empty();
        }

        @Override
        public Mono<AgentTask> resume(String taskId) {
            return Mono.empty();
        }

        @Override
        public Mono<AgentTask> retry(String taskId) {
            return Mono.empty();
        }

        @Override
        public Mono<List<AgentTask>> children(String taskId) {
            return Mono.just(List.of());
        }

        @Override
        public Mono<Integer> activeChildren(String parentTaskId) {
            return Mono.just(0);
        }

        @Override
        public Mono<Void> onChildCompleted(String parentTaskId) {
            synchronized (childCompleted) {
                childCompleted.add(parentTaskId);
            }
            return Mono.empty();
        }

        @Override
        public Mono<Long> count(String userId, TaskStatus status) {
            return Mono.just(0L);
        }

        List<String> childCompleted() {
            synchronized (childCompleted) {
                return List.copyOf(childCompleted);
            }
        }
    }

    static void await(java.util.function.BooleanSupplier condition, long timeoutMillis) {
        long deadline = System.currentTimeMillis() + timeoutMillis;
        while (System.currentTimeMillis() < deadline) {
            if (condition.getAsBoolean()) {
                return;
            }
            try {
                Thread.sleep(5);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                return;
            }
        }
        throw new AssertionError("condition not met within " + timeoutMillis + "ms");
    }
}