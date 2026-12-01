package com.example.grokbot.brain;

import com.example.grokbot.common.error.InvalidRequestException;
import com.example.grokbot.common.util.Ids;
import com.example.grokbot.attachment.AttachmentService;
import com.example.grokbot.knowledge.KnowledgeBaseService;
import com.example.grokbot.common.util.Texts;
import com.example.grokbot.deliverable.ensemble.EnsembleRun;
import com.example.grokbot.deliverable.ensemble.EnsembleService;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Mono;

/**
 * Default Brain Bot orchestration: ask the planner for a decomposition/route plan, delegate the
 * work to the ensemble runner, then expose plan, participant progress and the aggregated final
 * deliverable through one Brain run.
 */
@Service
public class DefaultBrainService implements BrainService {

    private static final Logger log = LoggerFactory.getLogger(DefaultBrainService.class);

    private final BrainPlanner planner;
    private final EnsembleService ensembleService;
    private final BrainRunRepository repository;
    private final AttachmentService attachmentService;
    private KnowledgeBaseService knowledgeBaseService;
    private final Clock clock;

    public DefaultBrainService(BrainPlanner planner, EnsembleService ensembleService,
            BrainRunRepository repository, AttachmentService attachmentService, Clock clock) {
        this.planner = planner;
        this.ensembleService = ensembleService;
        this.repository = repository;
        this.attachmentService = attachmentService;
        this.clock = clock;
    }

    @Override
    public Mono<BrainRunView> start(String userId, BrainCommand command) {
        return Mono.defer(() -> {
            if (Texts.isBlank(command.prompt())) {
                return Mono.error(new InvalidRequestException("prompt is required"));
            }
            return effectivePrompt(userId, command)
                    .flatMap(prompt -> planner.plan(userId, prompt, command.mode(),
                            command.aggregationFormat(), command.formats())
                    .flatMap(plan -> {
                        String title = Texts.isBlank(command.title())
                                ? "大脑 Bot 协调 · " + Texts.truncate(command.prompt().strip(), 32)
                                : command.title().strip();
                        EnsembleService.StartEnsembleCommand ensembleCommand =
                                new EnsembleService.StartEnsembleCommand(prompt, title,
                                        List.of(), plan.formats(), plan.mode(),
                                        plan.aggregationFormat());
                        return ensembleService.start(userId, ensembleCommand).map(ensemble -> {
                            Instant now = Instant.now(clock);
                            return new BrainRun(Ids.newId("brain"), userId,
                                    command.prompt().strip(), title, "RUNNING",
                                    ensemble.ensembleId(), plan, null, null, null, 0, null, null,
                                    now, now, null);
                        });
                    })
                    .flatMap(repository::save)
                    .flatMap(run -> ensembleService.get(userId, run.ensembleId())
                            .map(ensemble -> {
                                log.info("Brain run {} started: mode={} formats={} ensemble={}",
                                        run.brainRunId(), run.plan().mode(),
                                        run.plan().formats(), run.ensembleId());
                                return view(run, ensemble);
                            })));
        });
    }

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    public void setKnowledgeBaseService(KnowledgeBaseService knowledgeBaseService) {
        this.knowledgeBaseService = knowledgeBaseService;
    }

    private Mono<String> effectivePrompt(String userId, BrainCommand command) {
        Mono<java.util.List<String>> attachmentIds = knowledgeBaseService == null
                || com.example.grokbot.common.util.Texts.isBlank(command.knowledgeBaseId())
                        ? Mono.just(command.attachmentIds())
                        : knowledgeBaseService.attachmentIds(userId, command.knowledgeBaseId())
                                .map(kbIds -> {
                                    java.util.LinkedHashSet<String> merged =
                                            new java.util.LinkedHashSet<>(command.attachmentIds());
                                    merged.addAll(kbIds);
                                    return java.util.List.copyOf(merged);
                                });
        return attachmentIds.flatMap(ids -> {
            if (ids.isEmpty() || attachmentService == null) {
                return Mono.just(command.prompt().strip());
            }
            return attachmentService.contextFor(userId, ids)
                    .map(context -> context.text().isBlank() ? command.prompt().strip()
                            : command.prompt().strip() + "\n\n" + context.text());
        });
    }

    @Override
    public Mono<BrainRunView> get(String userId, String brainRunId) {
        return repository.findById(brainRunId)
                .filter(Optional::isPresent)
                .map(Optional::get)
                .filter(run -> run.userId().equals(userId))
                .switchIfEmpty(Mono.error(new com.example.grokbot.common.error.NotFoundException(
                        "brain run", brainRunId)))
                .flatMap(run -> ensembleService.get(userId, run.ensembleId())
                        .flatMap(ensemble -> sync(run, ensemble))
                        .onErrorResume(error -> {
                            if (run.finalArtifactId() != null) {
                                return Mono.just(view(run, null));
                            }
                            BrainRun failed = run.synced("FAILED", run.ensembleId(),
                                    run.finalArtifactId(), run.finalFileName(),
                                    run.finalMimeType(), run.finalSizeBytes(), run.summary(),
                                    Texts.truncate(error.toString(), 500), Instant.now(clock));
                            return repository.save(failed).thenReturn(view(failed, null));
                        }));
    }

    private Mono<BrainRunView> sync(BrainRun run, EnsembleRun ensemble) {
        if (ensemble == null) {
            return Mono.just(view(run, null));
        }
        if (run.status().equals(ensemble.status())
                && java.util.Objects.equals(run.finalArtifactId(), ensemble.finalArtifactId())) {
            return Mono.just(view(run, ensemble));
        }
        BrainRun synced = run.synced(ensemble.status(), ensemble.ensembleId(),
                ensemble.finalArtifactId(), ensemble.finalFileName(), ensemble.finalMimeType(),
                ensemble.finalSizeBytes(), ensemble.summary(), ensemble.error(),
                Instant.now(clock));
        return repository.save(synced).thenReturn(view(synced, ensemble));
    }

    @Override
    public Mono<List<BrainRunView>> list(String userId, int limit) {
        int size = limit <= 0 ? 20 : Math.min(limit, 100);
        return repository.findByUser(userId, size)
                .concatMap(run -> ensembleService.get(userId, run.ensembleId())
                        .map(ensemble -> view(run, ensemble))
                        .onErrorResume(error -> Mono.just(view(run, null))))
                .collectList();
    }

    private BrainRunView view(BrainRun run, EnsembleRun ensemble) {
        List<com.example.grokbot.deliverable.ensemble.EnsembleParticipant> participants =
                ensemble == null ? new ArrayList<>() : new ArrayList<>(ensemble.participants());
        return new BrainRunView(run.brainRunId(), run.userId(), run.prompt(), run.title(),
                run.status(), run.plan() == null ? "parallel" : run.plan().mode(),
                run.plan(), run.ensembleId(), participants, run.finalArtifactId(),
                run.finalFileName(), run.finalMimeType(), run.finalSizeBytes(), run.summary(),
                run.error(), run.createdAt(), run.updatedAt(), run.finishedAt());
    }
}