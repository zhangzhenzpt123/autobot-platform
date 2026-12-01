package com.example.grokbot.task;

import com.example.grokbot.agent.domain.AgentDefinition;
import com.example.grokbot.agent.domain.AgentExecutionContext;
import com.example.grokbot.agent.domain.AgentTask;
import com.example.grokbot.agent.domain.RunCheckpoint;
import com.example.grokbot.agent.factory.AgentFactory;
import com.example.grokbot.agent.repository.RunCheckpointRepository;
import com.example.grokbot.common.util.Texts;
import com.example.grokbot.context.AgentContextAssembler;
import com.example.grokbot.context.AssembledContext;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Mono;

/**
 * Default context factory: materialises the agent definition through the agent module's
 * {@link AgentFactory} (when that bean is available), folds the latest {@link RunCheckpoint} into
 * the run metadata and runs the single {@link AgentContextAssembler} so every runtime receives the
 * same budgeted context block (conversation summary, recent turns, memory, deliverables,
 * attachments). This is the one seam shared by chat, routines, API tasks and delegated subtasks.
 */
@Component
public class DefaultTaskExecutionContextFactory implements TaskExecutionContextFactory {

    private static final Logger log = LoggerFactory.getLogger(DefaultTaskExecutionContextFactory.class);

    /** Metadata key holding the last completed checkpoint step. */
    public static final String META_RESUME_FROM_STEP = "resumeFromStep";
    /** Metadata key holding the completed step labels. */
    public static final String META_COMPLETED_STEPS = "completedSteps";
    /** Metadata key holding the checkpoint id. */
    public static final String META_CHECKPOINT_ID = "checkpointId";
    /** Metadata key holding the assembled context prompt block. */
    public static final String META_CONTEXT_BLOCK = "contextBlock";
    /** Metadata key holding token/recall metrics of the assembled context. */
    public static final String META_CONTEXT_METRICS = "contextMetrics";

    private final RunCheckpointRepository checkpointRepository;
    private final ObjectProvider<AgentFactory> agentFactoryProvider;
    private final AgentFactory agentFactory;
    private final ObjectProvider<AgentContextAssembler> assemblerProvider;

    @Autowired
    public DefaultTaskExecutionContextFactory(RunCheckpointRepository checkpointRepository,
            ObjectProvider<AgentFactory> agentFactoryProvider,
            ObjectProvider<AgentContextAssembler> assemblerProvider) {
        this.checkpointRepository = checkpointRepository;
        this.agentFactoryProvider = agentFactoryProvider;
        this.agentFactory = null;
        this.assemblerProvider = assemblerProvider;
    }

    /** Test friendly constructor with an explicit (possibly {@code null}) agent factory. */
    DefaultTaskExecutionContextFactory(RunCheckpointRepository checkpointRepository,
            AgentFactory agentFactory) {
        this.checkpointRepository = checkpointRepository;
        this.agentFactoryProvider = null;
        this.agentFactory = agentFactory;
        this.assemblerProvider = null;
    }

    @Override
    public Mono<AgentExecutionContext> create(AgentTask task, String runId, String framework) {
        Mono<Optional<RunCheckpoint>> checkpoint = checkpointRepository
                .findLatestByTask(task.taskId())
                .map(Optional::of)
                .defaultIfEmpty(Optional.empty());
        Mono<AgentDefinition> definition = resolveDefinition(task).defaultIfEmpty(localDefinition(task));
        Mono<AgentExecutionContext> base = Mono.zip(definition, checkpoint)
                .map(tuple -> context(task, runId, framework, tuple.getT1(), tuple.getT2().orElse(null)));
        AgentContextAssembler assembler = resolveAssembler();
        if (assembler == null) {
            return base;
        }
        return base.flatMap(context -> assembler.assemble(task, context)
                .map(assembled -> withAssembledContext(context, assembled))
                .onErrorResume(error -> {
                    log.warn("Context assembly failed for task {}: {}", task.taskId(),
                            error.toString());
                    return Mono.just(context);
                }));
    }

    private AgentContextAssembler resolveAssembler() {
        return assemblerProvider == null ? null : assemblerProvider.getIfAvailable();
    }

    private AgentExecutionContext withAssembledContext(AgentExecutionContext context,
            AssembledContext assembled) {
        if (assembled == null || assembled.isEmpty()) {
            return context;
        }
        Map<String, Object> metadata = new LinkedHashMap<>(context.metadata());
        metadata.put(META_CONTEXT_BLOCK, assembled.text());
        metadata.put(META_CONTEXT_METRICS, assembled.metrics());
        metadata.put("contextSections", assembled.sectionTokens());
        return new AgentExecutionContext(context.userId(), context.botId(), context.taskId(),
                context.runId(), context.conversationId(), context.parentTaskId(), context.goal(),
                context.agent(), metadata);
    }

    private Mono<AgentDefinition> resolveDefinition(AgentTask task) {
        AgentFactory factory = agentFactory != null ? agentFactory
                : agentFactoryProvider == null ? null : agentFactoryProvider.getIfAvailable();
        if (factory == null) {
            return Mono.empty();
        }
        return factory.forTask(task).onErrorResume(error -> Mono.empty());
    }

    private AgentExecutionContext context(AgentTask task, String runId, String framework,
            AgentDefinition definition, RunCheckpoint checkpoint) {
        Map<String, Object> metadata = new LinkedHashMap<>();
        metadata.putAll(task.context());
        metadata.put("framework", framework);
        metadata.put("attempt", task.attempts());
        metadata.put("priority", task.priority() == null ? null : task.priority().name());
        if (checkpoint != null) {
            metadata.put(META_CHECKPOINT_ID, checkpoint.checkpointId());
            metadata.put(META_RESUME_FROM_STEP, checkpoint.stepIndex());
            metadata.put(META_COMPLETED_STEPS, checkpoint.completedSteps());
            metadata.put("lastCheckpointState", checkpoint.state());
        }
        return new AgentExecutionContext(
                task.userId(),
                task.botId(),
                task.taskId(),
                runId,
                task.conversationId(),
                task.parentTaskId(),
                task.goal(),
                definition,
                metadata);
    }

    /** Local fallback definition so the task runtime never fails because the factory is absent. */
    static AgentDefinition localDefinition(AgentTask task) {
        Instant now = Instant.now();
        String agentId = Texts.isBlank(task.agentId())
                ? "agent_" + (Texts.isBlank(task.botId()) ? task.taskId() : task.botId())
                : task.agentId();
        String name = Texts.isBlank(task.botId()) ? "worker" : task.botId();
        return new AgentDefinition(agentId, task.userId(), task.botId(), name, "worker", "",
                List.of(), List.of(), null, Map.of(), now, now);
    }
}
