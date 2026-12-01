package com.example.grokbot.deliverable.ensemble;

import com.example.grokbot.agent.domain.AgentTask;
import com.example.grokbot.artifact.ArtifactService;
import com.example.grokbot.bot.BotService;
import com.example.grokbot.bot.domain.BotProfile;
import com.example.grokbot.common.enums.TaskPriority;
import com.example.grokbot.common.enums.TaskStatus;
import com.example.grokbot.common.error.InvalidRequestException;
import com.example.grokbot.common.error.NotFoundException;
import com.example.grokbot.common.util.Ids;
import com.example.grokbot.common.util.Texts;
import com.example.grokbot.deliverable.BuiltinBotService;
import com.example.grokbot.deliverable.DeliverableDocument;
import com.example.grokbot.deliverable.DeliverableFormat;
import com.example.grokbot.deliverable.DeliverableGenerator;
import com.example.grokbot.deliverable.DeliverableRequest;
import com.example.grokbot.task.TaskService;
import com.example.grokbot.task.domain.SubmitTaskCommand;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;

/**
 * Runs several bots over the same prompt (in parallel or serially), waits for their tasks, asks the
 * synthesizer to consolidate the outputs, and renders/persists one final deliverable artifact.
 *
 * <p>Progress is kept in memory for fast polling and persisted to the {@code ensemble_runs}
 * collection so a run can be inspected after a restart; a RUNNING run whose child tasks already
 * finished is reconciled on read.
 */
@Service
public class DefaultEnsembleService implements EnsembleService {

    private static final Logger log = LoggerFactory.getLogger(DefaultEnsembleService.class);

    private static final int MAX_PARTICIPANTS = 8;
    private static final Duration PER_TASK_TIMEOUT = Duration.ofMinutes(5);
    private static final Duration RUN_TIMEOUT = Duration.ofMinutes(12);

    private final BuiltinBotService builtinBotService;
    private final BotService botService;
    private final TaskService taskService;
    private final ArtifactService artifactService;
    private final DeliverableGenerator generator;
    private final EnsembleSynthesizer synthesizer;
    private final EnsembleRunRepository repository;
    private final Clock clock;

    private final ConcurrentHashMap<String, EnsembleRun> active = new ConcurrentHashMap<>();

    public DefaultEnsembleService(BuiltinBotService builtinBotService, BotService botService,
            TaskService taskService, ArtifactService artifactService,
            DeliverableGenerator generator, EnsembleSynthesizer synthesizer,
            EnsembleRunRepository repository, Clock clock) {
        this.builtinBotService = builtinBotService;
        this.botService = botService;
        this.taskService = taskService;
        this.artifactService = artifactService;
        this.generator = generator;
        this.synthesizer = synthesizer;
        this.repository = repository;
        this.clock = clock;
    }

    @Override
    public Mono<EnsembleRun> start(String userId, StartEnsembleCommand command) {
        return Mono.defer(() -> {
            if (Texts.isBlank(command.prompt())) {
                return Mono.error(new InvalidRequestException("prompt is required"));
            }
            String mode = normalizeMode(command.mode());
            DeliverableFormat aggregationFormat;
            try {
                aggregationFormat = DeliverableFormat.from(command.aggregationFormat());
            } catch (RuntimeException error) {
                return Mono.error(new InvalidRequestException("Unsupported aggregation format: "
                        + command.aggregationFormat()));
            }
            return resolveBots(userId, command).flatMap(bots -> {
                if (bots.isEmpty()) {
                    return Mono.error(new InvalidRequestException(
                            "At least one bot is required for an ensemble run"));
                }
                if (bots.size() > MAX_PARTICIPANTS) {
                    return Mono.error(new InvalidRequestException(
                            "At most " + MAX_PARTICIPANTS + " bots can run in one ensemble"));
                }
                Instant now = Instant.now(clock);
                String title = Texts.isBlank(command.title())
                        ? "多 Bot 协作交付 · " + Texts.truncate(command.prompt().strip(), 36)
                        : command.title().strip();
                List<EnsembleParticipant> participants = bots.stream()
                        .map(bot -> new EnsembleParticipant(bot.botId(), bot.name(), bot.format(),
                                null, "QUEUED", null, null, null, null, null, null))
                        .toList();
                EnsembleRun run = new EnsembleRun(Ids.newId("ens"), userId, command.prompt().strip(),
                        title, mode, aggregationFormat.id(), "RUNNING", participants, null, null,
                        null, 0, null, null, now, now, null);
                return repository.save(run)
                        .doOnNext(saved -> active.put(saved.ensembleId(), saved))
                        .doOnNext(saved -> execute(saved)
                                .subscribeOn(Schedulers.boundedElastic())
                                .subscribe(ignored -> { },
                                        error -> log.warn("Ensemble run {} failed unexpectedly: {}",
                                                saved.ensembleId(), error.toString())))
                        .thenReturn(run);
            });
        });
    }

    private Mono<List<EnsembleBot>> resolveBots(String userId, StartEnsembleCommand command) {
        return builtinBotService.ensureBuiltins(userId).collectList().flatMap(builtins -> {
            Map<String, BotProfile> byId = new LinkedHashMap<>();
            Map<String, BotProfile> byFormat = new LinkedHashMap<>();
            for (BotProfile bot : builtins) {
                byId.put(bot.botId(), bot);
                Object format = bot.config().get("builtinFormat");
                if (format instanceof String value) {
                    byFormat.putIfAbsent(value, bot);
                }
            }
            if (!command.botIds().isEmpty()) {
                List<String> ids = new ArrayList<>(new LinkedHashSet<>(command.botIds()));
                return Flux.fromIterable(ids).concatMap(id -> {
                    BotProfile builtin = byId.get(id);
                    if (builtin != null) {
                        return Mono.just(toBot(builtin));
                    }
                    return botService.get(userId, id).map(this::toBot)
                            .switchIfEmpty(Mono.error(new NotFoundException("bot", id)));
                }).collectList();
            }
            if (!command.formats().isEmpty()) {
                List<String> formats = new ArrayList<>(new LinkedHashSet<>(command.formats()));
                return Flux.fromIterable(formats).concatMap(raw -> {
                    DeliverableFormat format = DeliverableFormat.from(raw);
                    BotProfile bot = byFormat.get(format.id());
                    return bot == null
                            ? Mono.error(new InvalidRequestException(
                                    "No built-in bot available for format " + format.id()))
                            : Mono.just(toBot(bot));
                }).collectList();
            }
            return Mono.just(builtins.stream().map(this::toBot).toList());
        });
    }

    private EnsembleBot toBot(BotProfile bot) {
        Object configured = bot.config().get("builtinFormat");
        if (configured == null) {
            configured = bot.config().get("deliverableFormat");
        }
        DeliverableFormat format = DeliverableFormat.fromNullable(
                configured == null ? null : String.valueOf(configured));
        return new EnsembleBot(bot.botId(), bot.name(),
                format == null ? DeliverableFormat.MARKDOWN.id() : format.id());
    }

    private String normalizeMode(String raw) {
        String mode = raw == null ? "parallel" : raw.trim().toLowerCase();
        return switch (mode) {
            case "", "parallel", "并行", "concurrent" -> "parallel";
            case "serial", "sequential", "串行" -> "serial";
            default -> throw new InvalidRequestException(
                    "Unsupported ensemble mode: " + raw + " (parallel|serial)");
        };
    }

    private Mono<EnsembleRun> execute(EnsembleRun run) {
        Flux<EnsembleParticipant> flow = "serial".equals(run.mode())
                ? Flux.fromIterable(run.participants())
                        .concatMap(participant -> executeParticipant(run, participant))
                : Flux.fromIterable(run.participants())
                        .flatMapSequential(participant -> executeParticipant(run, participant),
                                Math.max(1, run.participants().size()));
        return flow.collectList()
                .flatMap(participants -> finalizeRun(run, participants))
                .timeout(RUN_TIMEOUT)
                .onErrorResume(error -> {
                    log.warn("Ensemble run {} failed: {}", run.ensembleId(), error.toString());
                    return failRun(run.ensembleId(), error);
                });
    }

    private Mono<EnsembleParticipant> executeParticipant(EnsembleRun run,
            EnsembleParticipant participant) {
        Instant start = Instant.now(clock);
        Map<String, Object> context = new LinkedHashMap<>();
        context.put("ensembleId", run.ensembleId());
        context.put("ensembleMode", run.mode());
        context.put("origin", "ensemble");
        SubmitTaskCommand command = new SubmitTaskCommand(run.userId(), participant.botId(), null,
                null, run.prompt(), TaskPriority.NORMAL, null,
                "ensemble:" + run.ensembleId() + ":" + participant.botId(), context);
        return taskService.submit(command)
                .flatMap(task -> {
                    EnsembleParticipant running = participant.running(task.taskId(), start);
                    updateParticipant(run.ensembleId(), running);
                    return awaitTerminal(task.taskId(), Instant.now(clock).plus(PER_TASK_TIMEOUT))
                            .flatMap(done -> completeParticipant(run, running, done))
                            .onErrorResume(error -> {
                                taskService.cancel(task.taskId()).subscribe(null,
                                        cancelError -> log.debug(
                                                "Unable to cancel timed-out participant task {}: {}",
                                                task.taskId(), cancelError.toString()));
                                return Mono.just(running.completed("FAILED", null, null, null,
                                        Texts.truncate(error.toString(), 500), Instant.now(clock)));
                            });
                })
                .doOnNext(updated -> updateParticipant(run.ensembleId(), updated))
                .onErrorResume(error -> Mono.just(participant.completed("FAILED", null, null, null,
                        Texts.truncate(error.toString(), 500), Instant.now(clock))));
    }

    private Mono<EnsembleParticipant> completeParticipant(EnsembleRun run,
            EnsembleParticipant participant, AgentTask task) {
        String status = switch (task.status()) {
            case SUCCEEDED -> "SUCCEEDED";
            case CANCELLED -> "CANCELLED";
            default -> "FAILED";
        };
        String summary = Texts.truncate(task.resultSummary(), 4000);
        String error = task.error();
        return artifactService.findByTask(run.userId(), task.taskId()).next()
                .map(artifact -> participant.completed(status, artifact.artifactId(),
                        artifact.name(), summary, error, Instant.now(clock)))
                .defaultIfEmpty(participant.completed(status, null, null, summary, error,
                        Instant.now(clock)));
    }

    private Mono<AgentTask> awaitTerminal(String taskId, Instant deadline) {
        return taskService.get(taskId)
                .flatMap(task -> {
                    if (task.status() != null && task.status().isTerminal()) {
                        return Mono.just(task);
                    }
                    if (Instant.now(clock).isAfter(deadline)) {
                        return Mono.error(new IllegalStateException(
                                "Timed out waiting for participant task " + taskId));
                    }
                    return Mono.delay(Duration.ofMillis(400))
                            .then(awaitTerminal(taskId, deadline));
                });
    }

    private void updateParticipant(String ensembleId, EnsembleParticipant updated) {
        EnsembleRun next = active.compute(ensembleId, (key, current) ->
                current == null ? null : current.withParticipant(updated));
        if (next != null) {
            repository.save(next).subscribe(null, error -> log.warn(
                    "Unable to persist ensemble progress {}: {}", ensembleId, error.toString()));
        }
    }

    private Mono<EnsembleRun> finalizeRun(EnsembleRun run, List<EnsembleParticipant> participants) {
        EnsembleRun current = Optional.ofNullable(active.get(run.ensembleId()))
                .map(activeRun -> activeRun.withParticipants(participants))
                .orElseGet(() -> run.withParticipants(participants));
        active.put(run.ensembleId(), current);
        long succeeded = participants.stream().filter(EnsembleParticipant::succeeded).count();
        if (succeeded == 0) {
            return failRun(run.ensembleId(), new IllegalStateException(
                    "All participant bots failed; no final deliverable was produced"));
        }
        return synthesizer.synthesize(current).flatMap(synthesis -> {
            DeliverableFormat format = DeliverableFormat.from(current.aggregationFormat());
            Map<String, Object> metadata = new LinkedHashMap<>();
            metadata.put("ensembleId", current.ensembleId());
            metadata.put("ensembleMode", current.mode());
            metadata.put("ensembleAggregationFormat", format.id());
            metadata.put("ensembleBotIds", participants.stream()
                    .map(EnsembleParticipant::botId).toList());
            metadata.put("ensembleTaskIds", participants.stream()
                    .map(EnsembleParticipant::taskId).filter(id -> id != null).toList());
            metadata.put("ensembleParticipantArtifacts", participants.stream()
                    .filter(p -> p.artifactId() != null).map(EnsembleParticipant::artifactId).toList());
            metadata.put("ensembleSynthesizer", synthesis.usedModel() ? "model" : "rules");
            metadata.put("participantCount", participants.size());
            DeliverableRequest request = new DeliverableRequest(current.userId(), null, null,
                    format, current.title(), current.prompt(), synthesis.markdown(), metadata);
            return generator.generate(request).flatMap(document ->
                    persistFinalArtifact(current, document, synthesis));
        }).flatMap(next -> repository.save(next).thenReturn(next))
                .onErrorResume(error -> {
                    log.warn("Unable to aggregate ensemble {}: {}", run.ensembleId(),
                            error.toString());
                    return failRun(run.ensembleId(), error);
                });
    }

    private Mono<EnsembleRun> persistFinalArtifact(EnsembleRun run, DeliverableDocument document,
            EnsembleSynthesizer.Synthesis synthesis) {
        Instant now = Instant.now(clock);
        Map<String, Object> metadata = new LinkedHashMap<>(document.metadata());
        metadata.put("ensembleId", run.ensembleId());
        metadata.put("ensembleMode", run.mode());
        metadata.put("ensembleSynthesizer", synthesis.usedModel() ? "model" : "rules");
        ArtifactService.ArtifactCreateCommand command = new ArtifactService.ArtifactCreateCommand(
                run.userId(), null, null, null, document.fileName(), document.mimeType(),
                document.format().artifactType(), document.bytes(), metadata);
        return artifactService.create(command).map(artifact -> {
            EnsembleRun finished = run.succeeded(artifact.artifactId(), artifact.name(),
                    artifact.mimeType(), artifact.sizeBytes(),
                    Texts.truncate(synthesis.markdown(), 12000), now);
            active.put(finished.ensembleId(), finished);
            return finished;
        });
    }

    private Mono<EnsembleRun> failRun(String ensembleId, Throwable error) {
        String message = error == null ? "ensemble failed"
                : Texts.truncate(error.getMessage() == null ? error.getClass().getSimpleName()
                        : error.getMessage(), 1000);
        Instant now = Instant.now(clock);
        EnsembleRun current = active.get(ensembleId);
        if (current != null) {
            EnsembleRun failed = current.failed(message, now);
            active.put(ensembleId, failed);
            return repository.save(failed).thenReturn(failed);
        }
        return repository.findById(ensembleId)
                .map(Optional::orElseThrow)
                .map(run -> run.failed(message, now))
                .flatMap(repository::save);
    }

    @Override
    public Mono<EnsembleRun> get(String userId, String ensembleId) {
        return repository.findById(ensembleId)
                .filter(Optional::isPresent)
                .map(Optional::get)
                .filter(run -> run.userId().equals(userId))
                .map(run -> active.getOrDefault(ensembleId, run))
                .switchIfEmpty(Mono.error(new NotFoundException("ensemble", ensembleId)))
                .flatMap(this::reconcileIfNeeded);
    }

    /**
     * If the JVM restarted while a run was executing, derive participant states from the durable
     * tasks and finish the aggregation when all of them already terminated.
     */
    private Mono<EnsembleRun> reconcileIfNeeded(EnsembleRun run) {
        if (!"RUNNING".equals(run.status()) || active.containsKey(run.ensembleId())) {
            return Mono.just(run);
        }
        if (run.participants().isEmpty()
                || run.participants().stream().anyMatch(p -> p.taskId() == null)) {
            return Mono.just(run);
        }
        return Flux.fromIterable(run.participants())
                .flatMap(participant -> taskService.get(participant.taskId())
                        .map(task -> participant.completed(
                                task.status() == TaskStatus.SUCCEEDED ? "SUCCEEDED"
                                        : task.status() == TaskStatus.CANCELLED ? "CANCELLED"
                                        : "FAILED",
                                participant.artifactId(), participant.artifactName(),
                                Texts.truncate(task.resultSummary(), 4000), task.error(),
                                Instant.now(clock)))
                        .onErrorResume(error -> Mono.just(participant)))
                .collectList()
                .flatMap(participants -> {
                    boolean allTerminal = participants.stream().allMatch(participant ->
                            Set.of("SUCCEEDED", "FAILED", "CANCELLED").contains(participant.status()));
                    EnsembleRun updated = run.withParticipants(participants);
                    active.put(run.ensembleId(), updated);
                    if (!allTerminal) {
                        return repository.save(updated).thenReturn(updated);
                    }
                    finalizeRun(updated, participants)
                            .subscribeOn(Schedulers.boundedElastic())
                            .subscribe(ignored -> { }, error -> log.warn(
                                    "Unable to reconcile ensemble {}: {}", run.ensembleId(),
                                    error.toString()));
                    return Mono.just(updated);
                });
    }

    @Override
    public Mono<List<EnsembleRun>> list(String userId, int limit) {
        int size = limit <= 0 ? 20 : Math.min(limit, 100);
        return repository.findByUser(userId, size)
                .map(run -> active.getOrDefault(run.ensembleId(), run))
                .collectList();
    }

    private record EnsembleBot(String botId, String name, String format) {
    }
}