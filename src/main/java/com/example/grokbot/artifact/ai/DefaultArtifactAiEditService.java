package com.example.grokbot.artifact.ai;

import com.example.grokbot.artifact.ArtifactService;
import com.example.grokbot.agent.domain.AgentRun;
import com.example.grokbot.agent.repository.AgentRunRepository;
import com.example.grokbot.artifact.domain.Artifact;
import com.example.grokbot.bot.domain.BotProfile;
import com.example.grokbot.common.enums.RunStatus;
import com.example.grokbot.common.enums.TaskPriority;
import com.example.grokbot.common.error.InvalidRequestException;
import com.example.grokbot.common.error.NotFoundException;
import com.example.grokbot.common.util.Ids;
import com.example.grokbot.common.util.Texts;
import com.example.grokbot.deliverable.BuiltinBotService;
import com.example.grokbot.deliverable.DeliverableFormat;
import com.example.grokbot.deliverable.DeliverableGenerator;
import com.example.grokbot.deliverable.DeliverableRequest;
import com.example.grokbot.task.TaskService;
import com.example.grokbot.task.domain.SubmitTaskCommand;
import com.example.grokbot.tool.executor.deliverable.DeliverableFormatSupport;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Comparator;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Mono;

/**
 * AI-powered artifact editing: the current artifact content + the user's instruction are submitted
 * to the deliverable bot as a task; when the task completes the regenerated deliverable is saved as a
 * new version of the SAME artifact (id unchanged, version +1). Task-context marks the run so the
 * automatic deliverable listener does not create a duplicate artifact.
 */
@Service
public class DefaultArtifactAiEditService implements ArtifactAiEditService {

    private static final Logger log = LoggerFactory.getLogger(DefaultArtifactAiEditService.class);
    private static final int MAX_ARTIFACT_CHARS = 16000;
    private static final int MAX_INSTRUCTION_CHARS = 2000;

    private final ArtifactService artifacts;
    private final TaskService taskService;
    private final BuiltinBotService builtinBots;
    private final DeliverableGenerator generator;
    private final AiEditRunRepository repository;
    private final AgentRunRepository agentRuns;
    private final Clock clock;
    private final Set<String> applying = ConcurrentHashMap.newKeySet();

    public DefaultArtifactAiEditService(ArtifactService artifacts, TaskService taskService,
            BuiltinBotService builtinBots, DeliverableGenerator generator,
            AiEditRunRepository repository, AgentRunRepository agentRuns, Clock clock) {
        this.artifacts = artifacts;
        this.taskService = taskService;
        this.builtinBots = builtinBots;
        this.generator = generator;
        this.repository = repository;
        this.agentRuns = agentRuns;
        this.clock = clock;
    }

    @Override
    public Mono<AiEditRun> start(String userId, String artifactId, String instruction) {
        return Mono.defer(() -> {
            if (Texts.isBlank(instruction)) {
                return Mono.error(new InvalidRequestException("instruction is required"));
            }
            if (Texts.isBlank(userId)) {
                return Mono.error(new InvalidRequestException("userId is required"));
            }
            return artifacts.get(userId, artifactId).flatMap(artifact -> {
                if (!DeliverableFormatSupport.isTextMime(artifact.mimeType())) {
                    return Mono.error(new InvalidRequestException(
                            "Only text deliverables can be edited by AI: " + artifact.mimeType()));
                }
                DeliverableFormat format = DeliverableFormat.fromNullable(
                        DeliverableFormatSupport.detectFormat(artifact));
                if (format == null) {
                    return Mono.error(new InvalidRequestException(
                            "Unable to resolve deliverable format for " + artifactId));
                }
                return artifacts.download(userId, artifactId)
                        .map(bytes -> new String(bytes, StandardCharsets.UTF_8))
                        .flatMap(content -> builtinBots.ensureBuiltins(userId)
                                .filter(bot -> format.id().equals(String.valueOf(bot.config().get("builtinFormat"))))
                                .next()
                                .switchIfEmpty(Mono.error(new NotFoundException(
                                        "builtin deliverable bot", format.id())))
                                .flatMap(bot -> submit(userId, artifact, format, bot, content,
                                        instruction.strip())));
            });
        });
    }

    private Mono<AiEditRun> submit(String userId, Artifact artifact, DeliverableFormat format,
            BotProfile bot, String content, String instruction) {
        String editId = Ids.newId("aiedit");
        String goal = buildGoal(artifact, format, content, instruction);
        Map<String, Object> context = new LinkedHashMap<>();
        context.put("origin", "ai-edit");
        context.put("aiEditId", editId);
        context.put("aiEditTargetArtifactId", artifact.artifactId());
        context.put("aiEditBaseVersion", artifact.version());
        context.put("deliverableFormat", format.id());
        SubmitTaskCommand command = new SubmitTaskCommand(userId, bot.botId(), null, null, goal,
                TaskPriority.NORMAL, null, "ai-edit:" + editId, context);
        Instant now = Instant.now(clock);
        AiEditRun run = new AiEditRun(editId, userId, artifact.artifactId(), null, instruction,
                "RUNNING", artifact.version(), 0, artifact.name(), artifact.mimeType(), null, null,
                now, now, null);
        return repository.save(run)
                .flatMap(saved -> taskService.submit(command)
                        .map(task -> saved.withTask(task.taskId(), Instant.now(clock)))
                        .flatMap(repository::save));
    }

    @Override
    public Mono<AiEditRun> get(String userId, String artifactId, String editId) {
        return repository.findById(editId)
                .filter(Optional::isPresent)
                .map(Optional::get)
                .filter(run -> run.userId().equals(userId))
                .filter(run -> run.artifactId().equals(artifactId))
                .switchIfEmpty(Mono.error(new NotFoundException("ai edit run", editId)))
                .flatMap(run -> {
                    if (!"RUNNING".equals(run.status()) || Texts.isBlank(run.taskId())) {
                        return Mono.just(run);
                    }
                    return taskService.get(userId, run.taskId())
                            .flatMap(task -> {
                                if (!task.status().isTerminal()) {
                                    return Mono.just(run);
                                }
                                if ("SUCCEEDED".equals(task.status().name())) {
                                    return apply(run, task);
                                }
                                AiEditRun failed = run.failed(task.error() == null
                                        ? "AI edit task ended with " + task.status()
                                        : task.error(), Instant.now(clock));
                                return repository.save(failed);
                            })
                            .onErrorResume(error -> Mono.just(run));
                });
    }

    private Mono<AiEditRun> apply(AiEditRun run,
            com.example.grokbot.agent.domain.AgentTask task) {
        if (!applying.add(run.editId())) {
            return Mono.just(run);
        }
        return Mono.defer(() -> {
            // The task resultSummary is capped at 2k chars, which truncates large JSON designs.
            // Prefer the full output stored on the completed AgentRun.
            return agentRuns.findByTask(task.taskId())
                    .filter(agentRun -> agentRun.status() == RunStatus.COMPLETED
                            && !Texts.isBlank(agentRun.output()))
                    .sort(Comparator.comparing(AgentRun::finishedAt,
                            Comparator.nullsLast(Comparator.naturalOrder())).reversed())
                    .next()
                    .map(AgentRun::output)
                    .defaultIfEmpty(Texts.isBlank(task.resultSummary()) ? task.goal()
                            : task.resultSummary())
                    .flatMap(taskContent -> artifacts.get(run.userId(), run.artifactId())
                    .flatMap(base -> {
                        DeliverableFormat format = DeliverableFormat.fromNullable(
                                DeliverableFormatSupport.detectFormat(base));
                        if (format == null) {
                            return Mono.error(new InvalidRequestException(
                                    "Unable to resolve artifact format"));
                        }
                        String title = base.metadata().get("title") == null
                                ? base.name() : String.valueOf(base.metadata().get("title"));
                        DeliverableRequest request = new DeliverableRequest(run.userId(),
                                base.botId(), task.taskId(), format, title, null,
                                taskContent, Map.of("source", "ai-edit"));
                        return generator.generate(request);
                    })
                    .flatMap(document -> {
                        DeliverableFormatSupport.Preview preview = DeliverableFormatSupport.inspect(
                                document.format().id(), document.content());
                        if (!preview.valid()) {
                            return Mono.error(new InvalidRequestException(
                                    "AI generated invalid " + document.format().id()
                                            + " deliverable: " + preview.message()));
                        }
                        Map<String, Object> metadata = new LinkedHashMap<>();
                        metadata.put("editedBy", "ai");
                        metadata.put("aiEditId", run.editId());
                        metadata.put("aiEditTaskId", task.taskId());
                        metadata.put("aiInstruction", Texts.truncate(run.instruction(), 500));
                        metadata.put("deliverableFormat", document.format().id());
                        return artifacts.newVersion(run.userId(), run.artifactId(),
                                        document.bytes(), metadata)
                                .map(updated -> run.succeeded(updated.version(), updated.name(),
                                        updated.mimeType(),
                                        Texts.truncate(taskContent, 1000), Instant.now(clock)));
                    })
                    .flatMap(repository::save)
                    .doOnNext(saved -> log.info("AI edit {} applied to {} as version {}",
                            saved.editId(), saved.artifactId(), saved.newVersion()))
                    .onErrorResume(error -> {
                        AiEditRun failed = run.failed(Texts.truncate(
                                error.getMessage() == null ? error.toString() : error.getMessage(),
                                500), Instant.now(clock));
                        return repository.save(failed);
                    })
                    .doFinally(signal -> applying.remove(run.editId())));
        });
    }

    private String buildGoal(Artifact artifact, DeliverableFormat format, String content,
            String instruction) {
        String trimmed = Texts.truncate(content, MAX_ARTIFACT_CHARS);
        return """
                你是交付物编辑助手。请根据用户指令修改当前交付物，并输出完整的新版本。

                用户编辑指令：
                %s

                当前交付物（%s，版本 v%d，文件 %s）：
                %s

                要求：
                - 保留未被要求修改的内容与整体结构；
                - 输出完整交付物本身，不要只给差异或解释；
                - 保持 %s 格式合法、可直接打开；
                - 不要添加外部脚本或外部资源依赖。
                """.formatted(Texts.truncate(instruction, MAX_INSTRUCTION_CHARS), format.label(),
                artifact.version(), artifact.name(), trimmed, format.label());
    }
}