package com.example.grokbot.agent.support;

import com.example.grokbot.agent.domain.AgentDefinition;
import com.example.grokbot.agent.domain.AgentExecutionContext;
import com.example.grokbot.agent.domain.AgentMessage;
import com.example.grokbot.agent.domain.AgentTask;
import com.example.grokbot.agent.repository.AgentDefinitionRepository;
import com.example.grokbot.agent.repository.AgentMessageRepository;
import com.example.grokbot.bot.domain.BotProfile;
import com.example.grokbot.bot.repository.BotRepository;
import com.example.grokbot.common.enums.BotStatus;
import com.example.grokbot.common.enums.RunStatus;
import com.example.grokbot.common.enums.TaskPriority;
import com.example.grokbot.common.enums.TaskStatus;
import com.example.grokbot.infrastructure.config.AutoBotProperties;
import com.example.grokbot.infrastructure.persistence.InMemoryDocumentStore;
import com.example.grokbot.skill.SkillRegistry;
import com.example.grokbot.skill.domain.SkillDefinition;
import com.example.grokbot.task.TaskService;
import com.example.grokbot.task.domain.SubmitTaskCommand;
import com.example.grokbot.task.domain.TaskQuery;
import com.example.grokbot.tool.ToolInvoker;
import com.example.grokbot.tool.domain.ToolDefinition;
import com.example.grokbot.tool.domain.ToolExecutionResult;
import com.example.grokbot.tool.domain.ToolInvocation;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import org.springframework.beans.factory.ObjectProvider;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

/** Shared fakes and fixtures for the agent runtime module unit tests (no Spring context). */
public final class TestFixtures {

    private TestFixtures() {
    }

    public static AutoBotProperties properties() {
        AutoBotProperties properties = new AutoBotProperties();
        properties.getAgent().setFramework("deterministic");
        properties.getAgent().setMaxIters(4);
        properties.getLlm().setProvider("deterministic");
        properties.getLlm().setApiKey("");
        properties.getLlm().setModel("deterministic-model");
        return properties;
    }

    public static <T> ObjectProvider<T> provider(T value) {
        return new ObjectProvider<>() {
            @Override
            public T getObject() {
                if (value == null) {
                    throw new IllegalStateException("no bean");
                }
                return value;
            }

            @Override
            public T getObject(Object... args) {
                return getObject();
            }

            @Override
            public T getIfAvailable() {
                return value;
            }

            @Override
            public T getIfUnique() {
                return value;
            }
        };
    }

    public static <T> ObjectProvider<T> emptyProvider() {
        return provider(null);
    }

    public static AgentDefinition agent(String agentId, String role, String systemPrompt) {
        Instant now = Instant.now();
        return new AgentDefinition(agentId, "user-1", "bot-1", "Research Bot", role, systemPrompt,
                List.of("skill-summary"), List.of("fs.read"), "deterministic-model",
                Map.of("framework", "deterministic"), now, now);
    }

    public static AgentDefinition agent() {
        return agent("agent_bot-1", "researcher", "You are a research agent.");
    }

    public static AgentExecutionContext context(String goal, Map<String, Object> metadata) {
        return new AgentExecutionContext("user-1", "bot-1", "task-1", "run-1", "conv-1", null,
                goal, agent(), metadata);
    }

    public static AgentExecutionContext context(String goal) {
        return context(goal, Map.of());
    }

    public static BotProfile bot() {
        Instant now = Instant.now();
        return new BotProfile("bot-1", "user-1", "Research Bot", "researcher",
                "Researches topics and writes summaries.", "Always cite sources.", "gpt-test",
                BotStatus.ACTIVE, List.of("skill-summary"), List.of("fs.read"),
                Map.of("framework", "spring-ai"), now, now);
    }

    public static ToolDefinition tool(String toolId) {
        return new ToolDefinition(toolId, toolId, "Reads a file", null, null,
                Map.of("type", "object", "properties", Map.of("path", Map.of("type", "string"))),
                null, List.of(), true, Map.of(), Instant.now(), Instant.now());
    }

    public static AgentTask task(String taskId, String parentTaskId, TaskStatus status,
            String resultSummary) {
        Instant now = Instant.now();
        return new AgentTask(taskId, parentTaskId, "user-1", "bot-1", "agent_bot-1", "conv-1",
                "child goal", status, TaskPriority.NORMAL, Map.of(), resultSummary, null, 0, 3,
                null, null, null, "deterministic", now, now, now, null);
    }

    public static AgentTask runningTask(String taskId) {
        return task(taskId, "task-1", TaskStatus.RUNNING, null);
    }

    /** Recording {@link ToolInvoker} fake. */
    public static final class FakeToolInvoker implements ToolInvoker {
        public final List<ToolInvocation> invocations = new CopyOnWriteArrayList<>();

        @Override
        public Mono<ToolExecutionResult> invoke(ToolInvocation invocation) {
            invocations.add(invocation);
            return Mono.just(ToolExecutionResult.success(
                    "content of " + invocation.arguments().getOrDefault("path", "unknown")));
        }

        @Override
        public Mono<ToolExecutionResult> resume(String approvalId,
                com.example.grokbot.common.enums.ApprovalDecision decision) {
            return Mono.just(ToolExecutionResult.success("approved"));
        }
    }

    /** Fake {@link TaskService} that materialises child tasks in memory. */
    public static final class FakeTaskService implements TaskService {
        public final List<SubmitTaskCommand> submitted = new CopyOnWriteArrayList<>();
        private final Map<String, AgentTask> tasks = new ConcurrentHashMap<>();
        private final AtomicInteger counter = new AtomicInteger();
        private List<AgentTask> children = List.of();

        public void children(List<AgentTask> children) {
            this.children = children;
        }

        @Override
        public Mono<AgentTask> submit(SubmitTaskCommand command) {
            submitted.add(command);
            String taskId = "child-" + counter.incrementAndGet();
            AgentTask task = new AgentTask(taskId, command.parentTaskId(), command.userId(),
                    command.botId(), "agent_bot-1", command.conversationId(), command.goal(),
                    TaskStatus.QUEUED, command.priority(), command.context(), null, null, 0, 3,
                    null, null, command.idempotencyKey(), command.framework(), Instant.now(),
                    Instant.now(), null, null);
            tasks.put(taskId, task);
            return Mono.just(task);
        }

        @Override
        public Mono<AgentTask> get(String taskId) {
            return Mono.justOrEmpty(tasks.get(taskId));
        }

        @Override
        public Mono<AgentTask> get(String userId, String taskId) {
            return get(taskId);
        }

        @Override
        public Mono<List<AgentTask>> list(TaskQuery query) {
            return Mono.just(List.copyOf(tasks.values()));
        }

        @Override
        public Mono<AgentTask> cancel(String taskId) {
            return get(taskId);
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
            return get(taskId);
        }

        @Override
        public Mono<List<AgentTask>> children(String taskId) {
            return Mono.just(children);
        }

        @Override
        public Mono<Integer> activeChildren(String parentTaskId) {
            return Mono.just(children.size());
        }

        @Override
        public Mono<Void> onChildCompleted(String parentTaskId) {
            return Mono.empty();
        }

        @Override
        public Mono<Long> count(String userId, TaskStatus status) {
            return Mono.just((long) tasks.size());
        }
    }

    /** Fake {@link SkillRegistry} rendering deterministic instruction blocks. */
    public static final class FakeSkillRegistry implements SkillRegistry {
        private final Map<String, SkillDefinition> skills = new LinkedHashMap<>();

        @Override
        public Mono<Void> register(SkillDefinition skill) {
            skills.put(skill.skillId(), skill);
            return Mono.empty();
        }

        @Override
        public Mono<Void> unregister(String skillId) {
            skills.remove(skillId);
            return Mono.empty();
        }

        @Override
        public Mono<SkillDefinition> get(String skillId) {
            return Mono.justOrEmpty(skills.get(skillId));
        }

        @Override
        public Flux<SkillDefinition> list() {
            return Flux.fromIterable(skills.values());
        }

        @Override
        public Mono<Integer> reload() {
            return Mono.just(skills.size());
        }

        @Override
        public Mono<List<String>> renderInstructions(List<String> skillIds) {
            List<String> rendered = new ArrayList<>();
            if (skillIds != null) {
                for (String skillId : skillIds) {
                    rendered.add("Skill " + skillId + ": summarize with citations.");
                }
            }
            return Mono.just(rendered);
        }
    }

    /** Fake {@link BotRepository}. */
    public static final class FakeBotRepository implements BotRepository {
        private final Map<String, BotProfile> bots = new ConcurrentHashMap<>();

        public FakeBotRepository(BotProfile... profiles) {
            for (BotProfile profile : profiles) {
                bots.put(profile.botId(), profile);
            }
        }

        @Override
        public Mono<BotProfile> save(BotProfile bot) {
            bots.put(bot.botId(), bot);
            return Mono.just(bot);
        }

        @Override
        public Mono<BotProfile> findById(String userId, String botId) {
            BotProfile bot = bots.get(botId);
            if (bot == null || !userId.equals(bot.userId())) {
                return Mono.empty();
            }
            return Mono.just(bot);
        }

        @Override
        public Flux<BotProfile> findByUser(String userId, int limit, int offset) {
            return Flux.fromIterable(bots.values()).filter(bot -> userId.equals(bot.userId()));
        }

        @Override
        public Mono<Long> countByUser(String userId) {
            return findByUser(userId, 10, 0).count();
        }

        @Override
        public Mono<Boolean> archive(String userId, String botId, Instant now) {
            return Mono.just(true);
        }
    }

    /** Fake {@link AgentDefinitionRepository}. */
    public static final class FakeAgentDefinitionRepository implements AgentDefinitionRepository {
        public final Map<String, AgentDefinition> saved = new ConcurrentHashMap<>();

        @Override
        public Mono<AgentDefinition> save(AgentDefinition definition) {
            saved.put(definition.agentId(), definition);
            return Mono.just(definition);
        }

        @Override
        public Mono<AgentDefinition> findById(String userId, String agentId) {
            AgentDefinition definition = saved.get(agentId);
            if (definition == null || !userId.equals(definition.userId())) {
                return Mono.empty();
            }
            return Mono.just(definition);
        }

        @Override
        public Flux<AgentDefinition> findByBot(String userId, String botId) {
            return Flux.fromIterable(saved.values())
                    .filter(definition -> userId.equals(definition.userId())
                            && botId.equals(definition.botId()));
        }
    }

    /** Fake {@link AgentMessageRepository} backed by the shared in-memory document store. */
    public static AgentMessageRepository agentMessageRepository() {
        return new com.example.grokbot.agent.collaboration.DocumentStoreAgentMessageRepository(
                new InMemoryDocumentStore());
    }

    /** Convenience for result-side assertions. */
    public static String outputOf(RunStatus status, AgentTask task) {
        return status == RunStatus.COMPLETED ? task.resultSummary() : task.error();
    }

    public static Optional<AgentMessage> first(List<AgentMessage> messages) {
        return messages.isEmpty() ? Optional.empty() : Optional.of(messages.get(0));
    }
}
