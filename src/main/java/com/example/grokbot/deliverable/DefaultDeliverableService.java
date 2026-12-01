package com.example.grokbot.deliverable;

import com.example.grokbot.artifact.ArtifactService;
import com.example.grokbot.artifact.domain.Artifact;
import com.example.grokbot.common.enums.PlatformEventType;
import com.example.grokbot.common.error.InvalidRequestException;
import com.example.grokbot.chat.domain.DeepSeekChatOptions;
import com.example.grokbot.common.util.Texts;
import com.example.grokbot.deepseek.DeepSeekResearchService;
import com.example.grokbot.deliverable.quality.DeliverableQualityChecker;
import com.example.grokbot.deliverable.repair.DeliverableRepairService;
import com.example.grokbot.deliverable.routing.BotRouter;
import com.example.grokbot.infrastructure.config.AutoBotProperties;
import com.example.grokbot.event.EventPayloadKeys;
import com.example.grokbot.event.PlatformEventService;
import com.example.grokbot.tool.executor.deliverable.DeliverableFormatSupport;
import java.time.Clock;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Mono;

/** Generates deliverables with the deterministic template renderer and persists them as artifacts. */
@Service
public class DefaultDeliverableService implements DeliverableService {

    private static final Logger log = LoggerFactory.getLogger(DefaultDeliverableService.class);

    private final DeliverableGenerator generator;
    private final ArtifactService artifactService;
    private final BuiltinBotService builtinBotService;
    private final BotRouter botRouter;
    private final PlatformEventService events;
    private final Clock clock;
    private final DeliverableRepairService repairService;
    private final AutoBotProperties properties;
    private DeepSeekResearchService researchService;

    public DefaultDeliverableService(DeliverableGenerator generator, ArtifactService artifactService,
            BuiltinBotService builtinBotService, BotRouter botRouter, PlatformEventService events,
            Clock clock, DeliverableRepairService repairService, AutoBotProperties properties) {
        this.generator = generator;
        this.artifactService = artifactService;
        this.builtinBotService = builtinBotService;
        this.botRouter = botRouter;
        this.events = events;
        this.clock = clock;
        this.repairService = repairService;
        this.properties = properties;
    }

    /** Optional so unit tests and offline mode do not require the DeepSeek client. */
    @Autowired(required = false)
    public void setResearchService(DeepSeekResearchService researchService) {
        this.researchService = researchService;
    }

    @Override
    public Mono<DeliverableResult> generate(DeliverableRequest request) {
        if (request == null) {
            return Mono.error(new InvalidRequestException("Deliverable request is required"));
        }
        if (Texts.isBlank(request.userId())) {
            return Mono.error(new InvalidRequestException("userId is required"));
        }
        if (Texts.isBlank(request.prompt()) && Texts.isBlank(request.content())) {
            return Mono.error(new InvalidRequestException("prompt or content is required"));
        }
        return enrichDirectRequest(request)
                .flatMap(this::materializeResearchReport)
                .flatMap(enriched -> resolveFormat(enriched).flatMap(format -> {
                    DeliverableRequest formatted = new DeliverableRequest(enriched.userId(),
                            enriched.botId(), enriched.taskId(), format, enriched.title(),
                            enriched.prompt(), enriched.content(), enriched.metadata());
                    return emit(formatted, format, PlatformEventType.DELIVERABLE_GENERATING,
                            Map.of(EventPayloadKeys.GOAL, Texts.truncate(
                                    formatted.effectiveSource(), 500)))
                            .then(Mono.defer(() -> generator.generate(formatted)))
                            .flatMap(document -> validateAndPersist(formatted, document));
                }))
                .doOnError(error -> log.warn("Deliverable generation failed for user {}: {}",
                        request.userId(), error.toString(), error));
    }

    /**
     * Adds live DeepSeek search context to direct (non-task) deliverable prompts. Research is
     * best-effort: if the API is unavailable the original request is used unchanged.
     */
    private Mono<DeliverableRequest> enrichDirectRequest(DeliverableRequest request) {
        if (researchService == null || request.taskId() != null
                || Texts.isBlank(request.prompt())
                || !DeepSeekResearchService.looksLikeResearch(request.prompt())) {
            return Mono.just(request);
        }
        return researchService.enrich(request.prompt(),
                        new DeepSeekChatOptions(true, false, false))
                .map(enrichment -> {
                    Map<String, Object> metadata = new java.util.LinkedHashMap<>(request.metadata());
                    if (!enrichment.sources().isEmpty()) {
                        metadata.put("deepseekSources", enrichment.sources().stream()
                                .map(source -> Map.of("title", source.title(),
                                        "url", source.url(), "snippet", source.snippet()))
                                .toList());
                    }
                    metadata.put("deepseekAutoSearch", true);
                    log.info("Direct deliverable enriched with {} DeepSeek source(s)",
                            enrichment.sources().size());
                    String digest = researchDigest(request.title(), request.prompt(),
                            enrichment.sources());
                    return new DeliverableRequest(request.userId(), request.botId(),
                            request.taskId(), request.format(), request.title(),
                            request.prompt(), digest, metadata);
                })
                .onErrorResume(error -> {
                    log.warn("Direct DeepSeek research failed, using plain prompt: {}",
                            error.getMessage());
                    return Mono.just(request);
                });
    }

    private String researchDigest(String title, String prompt,
            java.util.List<DeepSeekResearchService.Source> sources) {
        String heading = Texts.isBlank(title) ? "AI 热点新闻" : title;
        StringBuilder markdown = new StringBuilder("# ").append(heading).append("\n\n");
        markdown.append("> ").append(Texts.isBlank(prompt) ? heading : prompt).append("\n\n");
        int index = 1;
        for (DeepSeekResearchService.Source source : sources) {
            markdown.append("## ").append(index++).append(". ")
                    .append(source.title() == null ? "来源" : source.title()).append("\n\n");
            if (!Texts.isBlank(source.snippet())) {
                markdown.append(source.snippet()).append("\n\n");
            }
            if (!Texts.isBlank(source.url())) {
                markdown.append("- 来源：").append(source.url()).append("\n\n");
            }
        }
        markdown.append("\n## 信息说明\n\n")
                .append("- 以上条目来自 DeepSeek 官方联网搜索实时结果，按检索顺序整理。\n")
                .append("- 点击来源链接可核对原文；发布方与时间以原文为准。\n");
        return markdown.toString();
    }

    /**
     * Direct research requests are materialized into a reviewable Markdown digest from the
     * real search sources. This avoids leaking the raw enriched prompt into the template renderer.
     */
    private Mono<DeliverableRequest> materializeResearchReport(DeliverableRequest request) {
        if (request.taskId() != null || !Boolean.TRUE.equals(
                request.metadata().get("deepseekAutoSearch"))
                || !Texts.isBlank(request.content())) {
            return Mono.just(request);
        }
        Object raw = request.metadata().get("deepseekSources");
        if (!(raw instanceof List<?> sources) || sources.isEmpty()) {
            return Mono.just(request);
        }
        String title = Texts.isBlank(request.title()) ? "AI 热点新闻" : request.title();
        StringBuilder markdown = new StringBuilder("# ").append(title).append("\n\n");
        markdown.append("> ").append(Texts.isBlank(request.prompt()) ? title : request.prompt())
                .append("\n\n");
        int index = 1;
        for (Object source : sources) {
            if (!(source instanceof Map<?, ?> map)) {
                continue;
            }
            String sourceTitle = map.get("title") == null ? "来源" + index
                    : String.valueOf(map.get("title"));
            String snippet = map.get("snippet") == null ? "" : String.valueOf(map.get("snippet"));
            String url = map.get("url") == null ? "" : String.valueOf(map.get("url"));
            markdown.append("## ").append(index++).append(". ").append(sourceTitle).append("\n\n");
            if (!Texts.isBlank(snippet)) {
                markdown.append(snippet).append("\n\n");
            }
            if (!Texts.isBlank(url)) {
                markdown.append("- 来源：").append(url).append("\n\n");
            }
        }
        StringBuilder takeaways = new StringBuilder("\n## 信息说明\n\n");
        takeaways.append("- 以上条目来自 DeepSeek 官方联网搜索实时结果，按检索顺序整理。\n")
                .append("- 点击来源链接可核对原文；发布方与时间以原文为准。\n");
        markdown.append(takeaways);
        return Mono.just(new DeliverableRequest(request.userId(), request.botId(),
                request.taskId(), request.format(), request.title(), request.prompt(),
                markdown.toString(), request.metadata()));
    }

    /**
     * Resolve the target format. An explicit format wins, then the selected bot's format; when
     * neither is present the router analyses the prompt (this is the "no bot selected" path).
     */
    private Mono<DeliverableFormat> resolveFormat(DeliverableRequest request) {
        if (request.format() != null) {
            return Mono.just(request.format());
        }
        Mono<DeliverableFormat> botFormat = Texts.isBlank(request.botId())
                ? Mono.empty()
                : builtinBotService.formatForBot(request.userId(), request.botId())
                        .flatMap(Mono::justOrEmpty);
        return botFormat.switchIfEmpty(Mono.defer(() -> {
            String prompt = Texts.isBlank(request.prompt())
                    ? request.effectiveSource() : request.prompt();
            if (Texts.isBlank(prompt)) {
                return Mono.just(DeliverableFormat.MARKDOWN);
            }
            return botRouter.route(request.userId(), prompt, null, null)
                    .map(route -> DeliverableFormat.from(route.format()))
                    .onErrorResume(error -> Mono.just(DeliverableFormat.MARKDOWN));
        }));
    }

    private Mono<DeliverableResult> validateAndPersist(DeliverableRequest request,
            DeliverableDocument document) {
        return validateAndPersist(request, document, 0);
    }

    /**
     * Validate -> (repair) -> re-render loop. A deliverable that fails structural validation or
     * has blocking quality findings gets a focused repair attempt with the concrete problem list
     * before the pipeline gives up; thin-but-valid documents get one optional polish pass.
     */
    private Mono<DeliverableResult> validateAndPersist(DeliverableRequest request,
            DeliverableDocument document, int attempt) {
        DeliverableFormat format = document.format();
        return emit(request, format, PlatformEventType.DELIVERABLE_VALIDATING,
                Map.of(EventPayloadKeys.MESSAGE, "validating " + format.id()))
                .then(Mono.fromCallable(() -> assess(format, document)))
                .flatMap(assessment -> assessment.needsRepair(properties, attempt)
                        && repairService.available()
                                ? repairOnce(request, document, attempt, assessment)
                                : complete(request, document, attempt, assessment));
    }

    private record Assessment(DeliverableFormatSupport.Preview preview,
            DeliverableQualityChecker.Report quality) {

        boolean needsRepair(AutoBotProperties properties, int attempt) {
            AutoBotProperties.Repair repair = properties.getDeliverable().getRepair();
            if (!repair.isEnabled() || attempt >= repair.getMaxAttempts()) {
                return false;
            }
            if (!preview.valid() || quality.hasErrors()) {
                return true;
            }
            return repair.isPolishEnabled() && attempt == 0
                    && quality.score() < repair.getPolishThreshold();
        }

        /** Findings for the repair prompt; structural errors first. */
        List<String> hints() {
            List<String> hints = new java.util.ArrayList<>();
            if (!preview.valid()) {
                hints.add("[error] " + preview.message());
            }
            hints.addAll(quality.hints(6));
            return hints;
        }
    }

    private Assessment assess(DeliverableFormat format, DeliverableDocument document) {
        DeliverableFormatSupport.Preview preview = DeliverableFormatSupport.inspect(format.id(),
                document.content());
        DeliverableQualityChecker.Report quality = DeliverableQualityChecker.inspect(format.id(),
                document.content(), document.metadata());
        return new Assessment(preview, quality);
    }

    private Mono<DeliverableResult> repairOnce(DeliverableRequest request,
            DeliverableDocument document, int attempt, Assessment assessment) {
        DeliverableFormat format = document.format();
        Map<String, Object> payload = basePayload(assessment);
        payload.put(EventPayloadKeys.REPAIR_ATTEMPT, attempt + 1);
        payload.put(EventPayloadKeys.REPAIR_ATTEMPTS, attempt + 1);
        String source = repairSource(request, document);
        return emit(request, format, PlatformEventType.DELIVERABLE_REPAIR_STARTED, payload)
                .then(repairService.repair(new DeliverableRepairService.RepairRequest(format,
                        document.title(), request.prompt(), source, assessment.hints(),
                        request.userId(), request.botId(), request.taskId())))
                .flatMap(repaired -> {
                    DeliverableRequest next = withRepairedSource(request, repaired.source(),
                            attempt + 1);
                    Map<String, Object> repairedPayload = basePayload(assessment);
                    repairedPayload.put(EventPayloadKeys.REPAIR_ATTEMPTS, attempt + 1);
                    repairedPayload.put(EventPayloadKeys.MESSAGE,
                            "repaired " + format.id() + " (" + repaired.chars() + " chars)");
                    return generator.generate(next)
                            .flatMap(repairedDocument -> emit(request, format,
                                    PlatformEventType.DELIVERABLE_REPAIRED, repairedPayload)
                                    .then(validateAndPersist(next, repairedDocument, attempt + 1)));
                })
                .switchIfEmpty(Mono.defer(() -> {
                    log.info("No usable repair for {} deliverable (attempt {})", format.id(),
                            attempt + 1);
                    Map<String, Object> failed = basePayload(assessment);
                    failed.put(EventPayloadKeys.REPAIR_ATTEMPTS, attempt);
                    failed.put(EventPayloadKeys.MESSAGE,
                            "repair unavailable or returned no change");
                    return emit(request, format, PlatformEventType.DELIVERABLE_REPAIR_FAILED,
                            failed)
                            .then(complete(request, document, attempt, assessment));
                }));
    }

    private Mono<DeliverableResult> complete(DeliverableRequest request,
            DeliverableDocument document, int attempt, Assessment assessment) {
        DeliverableFormat format = document.format();
        Map<String, Object> payload = basePayload(assessment);
        payload.put(EventPayloadKeys.REPAIR_ATTEMPTS, attempt);
        if (!assessment.preview().valid()) {
            return emit(request, format, PlatformEventType.DELIVERABLE_VALIDATION_FAILED, payload)
                    .then(Mono.error(new InvalidRequestException(
                            "Rendered " + format.id() + " is invalid: "
                                    + assessment.preview().message())));
        }
        return emit(request, format, PlatformEventType.DELIVERABLE_VALIDATED, payload)
                .then(persist(request, decorate(document, assessment, attempt)));
    }

    private Map<String, Object> basePayload(Assessment assessment) {
        Map<String, Object> payload = new java.util.LinkedHashMap<>();
        payload.put(EventPayloadKeys.VALID, assessment.preview().valid());
        payload.put(EventPayloadKeys.MESSAGE, assessment.preview().message());
        payload.put(EventPayloadKeys.DETAILS, assessment.preview().details());
        payload.put(EventPayloadKeys.QUALITY_SCORE, assessment.quality().score());
        payload.put(EventPayloadKeys.FINDINGS, assessment.quality().findings().size());
        return payload;
    }

    private DeliverableDocument decorate(DeliverableDocument document, Assessment assessment,
            int attempt) {
        Map<String, Object> metadata = new java.util.LinkedHashMap<>(document.metadata());
        metadata.put("qualityScore", assessment.quality().score());
        metadata.put("qualityFindings", assessment.quality().findings().size());
        metadata.put("repairAttempts", attempt);
        if (attempt > 0) {
            metadata.put("repaired", true);
        }
        return new DeliverableDocument(document.format(), document.fileName(),
                document.mimeType(), document.content(), document.binaryContent(),
                document.title(), metadata);
    }

    private String repairSource(DeliverableRequest request, DeliverableDocument document) {
        String source = document.format() == DeliverableFormat.PPTX
                ? request.effectiveSource() : document.content();
        return Texts.isBlank(source) ? request.effectiveSource() : source;
    }

    private DeliverableRequest withRepairedSource(DeliverableRequest request, String source,
            int attempt) {
        Map<String, Object> metadata = new java.util.LinkedHashMap<>(request.metadata());
        metadata.put("repairAttempts", attempt);
        return new DeliverableRequest(request.userId(), request.botId(), request.taskId(),
                request.format(), request.title(), request.prompt(), source, metadata);
    }

    /** Best effort event emission; a broken event bus must never break generation. */
    private Mono<Void> emit(DeliverableRequest request, DeliverableFormat format,
            PlatformEventType type, Map<String, Object> payload) {
        if (events == null) {
            return Mono.empty();
        }
        Map<String, Object> safe = new java.util.LinkedHashMap<>();
        if (payload != null) {
            safe.putAll(payload);
        }
        safe.put(EventPayloadKeys.DELIVERABLE_FORMAT, format.id());
        if (!Texts.isBlank(request.title())) {
            safe.put(EventPayloadKeys.TITLE, request.title());
        }
        safe.values().removeIf(java.util.Objects::isNull);
        return events.emit(request.userId(), request.botId(), request.taskId(), null, null, null,
                        type, safe)
                .then()
                .onErrorResume(error -> {
                    log.debug("Deliverable event {} failed: {}", type, error.toString());
                    return Mono.empty();
                });
    }

    private Mono<DeliverableResult> persist(DeliverableRequest request, DeliverableDocument document) {
        if (request.taskId() != null) {
            return artifactService.findByTask(request.userId(), request.taskId())
                    .filter(artifact -> matchesFormat(artifact, document.format()))
                    .next()
                    .map(artifact -> toResult(artifact, document.format()))
                    .switchIfEmpty(Mono.defer(() -> create(request, document)));
        }
        return create(request, document);
    }

    /**
     * A task may already have produced an artifact itself (the model can call artifact.create).
     * In that case do not create a second deliverable for the same task/format.
     */
    private boolean matchesFormat(Artifact artifact, DeliverableFormat format) {
        Object explicit = artifact.metadata().get("deliverableFormat");
        if (explicit != null) {
            return format.id().equals(String.valueOf(explicit));
        }
        String name = artifact.name() == null ? "" : artifact.name().toLowerCase();
        String mime = artifact.mimeType() == null ? "" : artifact.mimeType().toLowerCase();
        return name.endsWith("." + format.extension())
                || mime.equalsIgnoreCase(format.mimeType());
    }

    private Mono<DeliverableResult> create(DeliverableRequest request, DeliverableDocument document) {
        ArtifactService.ArtifactCreateCommand command = new ArtifactService.ArtifactCreateCommand(
                request.userId(), request.botId(), request.taskId(), null,
                document.fileName(), document.mimeType(), document.format().artifactType(),
                document.bytes(), document.metadata());
        return artifactService.create(command)
                .doOnNext(artifact -> log.info("Deliverable artifact {} created for bot {} task {} ({})",
                        artifact.artifactId(), request.botId(), request.taskId(), document.format().id()))
                .map(this::toResult);
    }

    private DeliverableResult toResult(Artifact artifact) {
        return toResult(artifact, DeliverableFormat.fromNullable(
                String.valueOf(artifact.metadata().get("deliverableFormat"))));
    }

    private DeliverableResult toResult(Artifact artifact, DeliverableFormat fallbackFormat) {
        DeliverableFormat format = DeliverableFormat.fromNullable(
                String.valueOf(artifact.metadata().get("deliverableFormat")));
        if (format == null) {
            format = fallbackFormat;
        }
        String formatId = format == null ? DeliverableFormat.MARKDOWN.id() : format.id();
        String formatLabel = format == null ? DeliverableFormat.MARKDOWN.label() : format.label();
        return new DeliverableResult(
                artifact.artifactId(),
                artifact.userId(),
                artifact.botId(),
                artifact.taskId(),
                formatId,
                formatLabel,
                artifact.name(),
                artifact.mimeType(),
                artifact.sizeBytes(),
                String.valueOf(artifact.metadata().getOrDefault("title", artifact.name())),
                "/v1/artifacts/" + artifact.artifactId() + "/content",
                artifact.createdAt());
    }

    @Override
    public Mono<DeliverableResult> generateForTask(String userId, String botId, String taskId,
            String title, String content) {
        return generateForTask(userId, botId, taskId, title, content,
                Map.of("source", "task"));
    }

    @Override
    public Mono<DeliverableResult> generateForTask(String userId, String botId, String taskId,
            String title, String content, Map<String, Object> metadata) {
        Map<String, Object> safeMetadata = new java.util.LinkedHashMap<>();
        safeMetadata.put("source", "task");
        if (metadata != null) {
            safeMetadata.putAll(metadata);
        }
        return builtinBotService.formatForBot(userId, botId)
                .flatMap(format -> {
                    if (format.isEmpty()) {
                        return Mono.empty();
                    }
                    return generate(new DeliverableRequest(userId, botId, taskId, format.get(),
                            null, title, content, safeMetadata));
                });
    }

    @Override
    public Mono<List<DeliverableFormatDescriptor>> formats(String userId) {
        return builtinBotService.ensureBuiltins(userId)
                .collectList()
                .map(bots -> {
                    java.util.Map<String, com.example.grokbot.bot.domain.BotProfile> byFormat =
                            new java.util.LinkedHashMap<>();
                    for (var bot : bots) {
                        Object value = bot.config().get("builtinFormat");
                        if (value instanceof String format && !byFormat.containsKey(format)) {
                            byFormat.put(format, bot);
                        }
                    }
                    return java.util.Arrays.stream(DeliverableFormat.values())
                            .map(format -> {
                                var bot = byFormat.get(format.id());
                                return new DeliverableFormatDescriptor(format.id(), format.label(),
                                        format.extension(), format.mimeType(), format.description(),
                                        bot == null ? null : bot.botId(),
                                        bot == null ? null : bot.name());
                            })
                            .toList();
                });
    }
}