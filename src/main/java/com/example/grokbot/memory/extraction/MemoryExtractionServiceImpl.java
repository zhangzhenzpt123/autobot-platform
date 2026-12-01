package com.example.grokbot.memory.extraction;

import com.example.grokbot.agent.runtime.LlmGateway;
import com.example.grokbot.common.enums.MemoryLayer;
import com.example.grokbot.common.enums.MemoryType;
import com.example.grokbot.common.enums.PlatformEventType;
import com.example.grokbot.common.error.InvalidRequestException;
import com.example.grokbot.common.util.Ids;
import com.example.grokbot.common.util.JsonUtils;
import com.example.grokbot.common.util.Texts;
import com.example.grokbot.event.EventPayloadKeys;
import com.example.grokbot.event.PlatformEventService;
import com.example.grokbot.memory.MemoryExtractionService;
import com.example.grokbot.memory.MemoryWriteService;
import com.example.grokbot.memory.config.MemoryProperties;
import com.example.grokbot.memory.domain.AgentMemory;
import com.example.grokbot.memory.domain.MemoryJob;
import com.example.grokbot.memory.domain.MemoryLifecycle;
import com.example.grokbot.memory.domain.MemoryWriteCommand;
import com.example.grokbot.memory.repository.MemoryJobQueue;
import com.example.grokbot.memory.repository.MemoryRepository;
import com.fasterxml.jackson.databind.JsonNode;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;

/**
 * Durable asynchronous memory extraction. {@code submit()} only persists a PENDING job and returns;
 * a worker (scheduled loop or {@link #processPending(int)}) claims jobs, asks the LLM gateway for a
 * strict JSON extraction (deterministic fallback when the gateway is absent or fails), validates
 * limits, dedupes by content hash, persists memories through {@link MemoryWriteService} and marks
 * the job DONE/FAILED with a bounded retry budget. Nothing here blocks the event loop.
 */
@Service
public class MemoryExtractionServiceImpl implements MemoryExtractionService {

    private static final Logger log = LoggerFactory.getLogger(MemoryExtractionServiceImpl.class);
    private static final String MEMORY_MARKER = "MEMORY_EXTRACTOR";

    private final MemoryJobQueue jobQueue;
    private final MemoryWriteService memoryWriteService;
    private final MemoryRepository memoryRepository;
    private final ObjectProvider<LlmGateway> llmGateway;
    private final ObjectProvider<PlatformEventService> eventService;
    private final MemoryProperties properties;

    public MemoryExtractionServiceImpl(MemoryJobQueue jobQueue, MemoryWriteService memoryWriteService,
            MemoryRepository memoryRepository, ObjectProvider<LlmGateway> llmGateway,
            ObjectProvider<PlatformEventService> eventService, MemoryProperties properties) {
        this.jobQueue = jobQueue;
        this.memoryWriteService = memoryWriteService;
        this.memoryRepository = memoryRepository;
        this.llmGateway = llmGateway;
        this.eventService = eventService;
        this.properties = properties;
    }

    @Override
    public Mono<Void> submit(MemoryExtractionRequest request) {
        return Mono.defer(() -> {
            if (request == null || request.userId() == null || request.userId().isBlank()) {
                return Mono.error(new InvalidRequestException("userId is required to extract memories"));
            }
            Instant now = Instant.now();
            MemoryJob job = new MemoryJob(Ids.newId("mjob"), request.userId(), request.botId(),
                    request.conversationId(), request.taskId(), request.goal(), request.result(),
                    MemoryJobQueue.STATUS_PENDING, 0, List.of(), null, request.metadata(), now, now);
            return jobQueue.save(job).then();
        }).subscribeOn(Schedulers.boundedElastic());
    }

    @Override
    public Mono<Integer> processPending(int batchSize) {
        int limit = batchSize <= 0 ? properties.getExtraction().getBatchSize() : batchSize;
        return recoverStaleJobs(limit)
                .then(Mono.defer(() -> jobQueue.findPending(limit)
                        .concatMap(job -> jobQueue.claim(job.jobId(), Instant.now())
                                .flatMap(claimed -> Boolean.TRUE.equals(claimed)
                                        ? processJob(job)
                                        : Mono.just(0)))
                        .reduce(0, Integer::sum)))
                .subscribeOn(Schedulers.boundedElastic());
    }

    /**
     * Requeues jobs left in PROCESSING by a crashed worker. They would otherwise stay invisible:
     * findPending only scans PENDING and nothing else resets PROCESSING.
     */
    private Mono<Void> recoverStaleJobs(int limit) {
        Duration timeout = properties.getExtraction().getStaleProcessingTimeout();
        Instant before = Instant.now().minus(timeout == null || timeout.isNegative()
                ? Duration.ofMinutes(10) : timeout);
        return jobQueue.findStaleProcessing(before, Math.max(1, limit))
                .concatMap(job -> jobQueue.requeue(job.jobId(),
                        "recovered stale PROCESSING job", Instant.now()))
                .then();
    }

    private Mono<Integer> processJob(MemoryJob job) {
        if (!worthExtracting(job)) {
            return jobQueue.markDone(job.jobId(), List.of(), Instant.now()).thenReturn(1);
        }
        return extractCandidates(job)
                .flatMap(candidates -> persistCandidates(job, candidates))
                .flatMap(memoryIds -> jobQueue.markDone(job.jobId(), memoryIds, Instant.now())
                        .doOnNext(done -> {
                            if (Boolean.TRUE.equals(done)) {
                                emitExtracted(job, memoryIds);
                            }
                        })
                        .thenReturn(1))
                .onErrorResume(error -> failJob(job, error).thenReturn(1));
    }

    /** Skips empty or purely trivial outcomes so the memory store is not polluted. */
    private static boolean worthExtracting(MemoryJob job) {
        String goal = job.goal() == null ? "" : job.goal().strip();
        String result = job.result() == null ? "" : job.result().strip();
        if (goal.length() + result.length() < 24) {
            return false;
        }
        return !(result.equalsIgnoreCase("ok") || result.equalsIgnoreCase("done")
                || result.equalsIgnoreCase("已完成"));
    }

    private Mono<Void> failJob(MemoryJob job, Throwable error) {
        Instant now = Instant.now();
        int attempts = job.attempts() + 1;
        int maxAttempts = Math.max(1, properties.getExtraction().getMaxAttempts());
        String message = Texts.truncate(error == null ? "unknown error" : error.toString(), 500);
        if (attempts >= maxAttempts) {
            log.warn("Memory extraction job {} failed permanently after {} attempts: {}", job.jobId(),
                    attempts, message);
            return jobQueue.markFailed(job.jobId(), message, now).then();
        }
        log.info("Memory extraction job {} failed (attempt {}/{}), requeued: {}", job.jobId(), attempts,
                maxAttempts, message);
        return jobQueue.requeue(job.jobId(), message, now).then();
    }

    private Mono<List<MemoryCandidate>> extractCandidates(MemoryJob job) {
        LlmGateway gateway = llmGateway.getIfAvailable();
        if (gateway == null || !gateway.available()) {
            return Mono.just(deterministicFallback(job));
        }
        LlmGateway.LlmRequest request = new LlmGateway.LlmRequest(systemPrompt(), userPrompt(job),
                List.of(), 0.1, 1500, Map.of("task", "memory-extraction"));
        return gateway.json(request)
                .timeout(properties.getExtraction().getLlmTimeout())
                .map(json -> parseCandidates(json, job))
                .filter(candidates -> !candidates.isEmpty())
                .switchIfEmpty(Mono.fromSupplier(() -> deterministicFallback(job)))
                .onErrorResume(error -> {
                    log.warn("LLM memory extraction failed for job {}, using deterministic fallback: {}",
                            job.jobId(), error.toString());
                    return Mono.just(deterministicFallback(job));
                })
                .subscribeOn(Schedulers.boundedElastic());
    }

    private Mono<List<String>> persistCandidates(MemoryJob job, List<MemoryCandidate> candidates) {
        if (candidates.isEmpty()) {
            return Mono.just(List.of());
        }
        return existingContentHashes(job)
                .map(existing -> dedupe(candidates, existing))
                .flatMap(unique -> Flux.fromIterable(unique)
                        .concatMap(candidate -> memoryWriteService
                                .rememberAndReturn(commandFor(job, candidate))
                                .map(AgentMemory::memoryId))
                        .collectList());
    }

    private Mono<Set<String>> existingContentHashes(MemoryJob job) {
        return memoryRepository.findByScope(job.userId(), job.botId(), 500)
                .map(memory -> contentHash(memory.content()))
                .collect(java.util.stream.Collectors.toSet())
                .onErrorResume(error -> {
                    log.debug("Unable to load existing memory hashes: {}", error.toString());
                    return Mono.just(Set.<String>of());
                });
    }

    private static List<MemoryCandidate> dedupe(List<MemoryCandidate> candidates, Set<String> existing) {
        Set<String> seen = new LinkedHashSet<>(existing);
        List<MemoryCandidate> unique = new ArrayList<>();
        for (MemoryCandidate candidate : candidates) {
            String hash = contentHash(candidate.content());
            if (seen.add(hash)) {
                unique.add(candidate);
            }
        }
        return unique;
    }

    private MemoryWriteCommand commandFor(MemoryJob job, MemoryCandidate candidate) {
        Map<String, Object> metadata = new LinkedHashMap<>();
        metadata.put("contentHash", contentHash(candidate.content()));
        metadata.put("extractionJobId", job.jobId());
        metadata.put("source", "memory-extraction");
        if (job.taskId() != null) {
            metadata.put("taskId", job.taskId());
        }
        return new MemoryWriteCommand(job.userId(), job.botId(), null, job.conversationId(),
                job.taskId(), candidate.type(), candidate.layer(), candidate.content(), null,
                candidate.tags(), metadata, candidate.importance(), "memory-extraction");
    }

    private List<MemoryCandidate> parseCandidates(String json, MemoryJob job) {
        try {
            JsonNode root = JsonUtils.read(json);
            JsonNode array = root.isArray() ? root : root.path("memories");
            if (!array.isArray()) {
                return List.of();
            }
            int maxMemories = Math.max(1, properties.getExtraction().getMaxMemoriesPerJob());
            List<MemoryCandidate> candidates = new ArrayList<>();
            for (JsonNode node : array) {
                if (candidates.size() >= maxMemories) {
                    break;
                }
                String content = node.path("content").asText("");
                if (content.isBlank()) {
                    continue;
                }
                MemoryType type = parseType(node.path("type").asText(""));
                MemoryLayer layer = parseLayer(node.path("layer").asText(""), type);
                double importance = node.path("importance").asDouble(0.5);
                importance = Math.max(properties.getExtraction().getMinImportance(),
                        Math.min(1.0, importance));
                List<String> tags = new ArrayList<>();
                for (JsonNode tag : node.path("tags")) {
                    if (tag.isTextual() && !tag.asText().isBlank()) {
                        tags.add(tag.asText());
                    }
                }
                candidates.add(new MemoryCandidate(type, layer,
                        Texts.truncate(content.strip(),
                                properties.getExtraction().getMaxContentChars()),
                        importance, List.copyOf(tags)));
            }
            return List.copyOf(candidates);
        } catch (RuntimeException error) {
            log.warn("Invalid memory extraction JSON for job {}: {}", job.jobId(), error.toString());
            return List.of();
        }
    }

    /**
     * Deterministic offline extraction: one EPISODE summarising goal + result, plus PREFERENCE
     * memories detected from explicit user preference markers.
     */
    private List<MemoryCandidate> deterministicFallback(MemoryJob job) {
        List<MemoryCandidate> candidates = new ArrayList<>();
        String summary = summarize(job.goal(), job.result());
        if (!summary.isBlank()) {
            candidates.add(new MemoryCandidate(MemoryType.EPISODE, MemoryLayer.EPISODIC, summary, 0.6,
                    List.of("episode", "auto-extracted")));
        }
        int maxMemories = Math.max(1, properties.getExtraction().getMaxMemoriesPerJob());
        for (String preference : detectPreferences(job.goal() + "\n" + job.result())) {
            if (candidates.size() >= maxMemories) {
                break;
            }
            candidates.add(new MemoryCandidate(MemoryType.PREFERENCE, MemoryLayer.SEMANTIC,
                    preference, 0.7, List.of("preference", "auto-extracted")));
        }
        return List.copyOf(candidates);
    }

    private String summarize(String goal, String result) {
        String goalText = goal == null ? "" : goal.strip();
        String resultText = result == null ? "" : result.strip();
        if (goalText.isBlank() && resultText.isBlank()) {
            return "";
        }
        String outcome = resultText.isBlank() ? "(no result recorded)" : Texts.truncate(resultText, 600);
        return Texts.truncate("Task goal: " + goalText + " | Outcome: " + outcome,
                properties.getExtraction().getMaxContentChars());
    }

    private List<String> detectPreferences(String text) {
        if (text == null || text.isBlank()) {
            return List.of();
        }
        List<String> markers = List.of("prefer", "preference", "always", "never", "do not", "don't",
                "please use", "from now on", "喜欢", "偏好", "不要", "总是", "以后");
        List<String> preferences = new ArrayList<>();
        for (String sentence : text.split("[.!?。！？\\n]")) {
            String normalized = sentence.strip();
            if (normalized.length() < 8) {
                continue;
            }
            String lower = normalized.toLowerCase(Locale.ROOT);
            boolean matches = markers.stream().anyMatch(lower::contains);
            if (matches) {
                preferences.add(Texts.truncate("User preference: " + normalized,
                        properties.getExtraction().getMaxContentChars()));
            }
            if (preferences.size() >= 3) {
                break;
            }
        }
        return preferences;
    }

    private String systemPrompt() {
        int maxMemories = Math.max(1, properties.getExtraction().getMaxMemoriesPerJob());
        return MEMORY_MARKER + "\n"
                + "You are the long term memory extraction worker of a persistent agent platform.\n"
                + "Extract only durable, reusable memories from one completed task.\n"
                + "Respond with JSON only, no prose, using this shape:\n"
                + "{\"memories\":[{\"type\":\"EPISODE\",\"layer\":\"EPISODIC\","
                + "\"content\":\"...\",\"importance\":0.6,\"tags\":[\"episode\"]}]}\n"
                + "Allowed types: PREFERENCE, FACT, EPISODE, EXPERIENCE, PROJECT_CONTEXT, PROCEDURE.\n"
                + "Allowed layers: EPISODIC, SEMANTIC.\n"
                + "Rules: at most " + maxMemories + " memories; importance in [0,1]; never store "
                + "secrets, api keys, passwords or tokens; do not restate transient chatter; merge "
                + "duplicates; write in the user's language; content must be self contained.";
    }

    private String userPrompt(MemoryJob job) {
        String goal = job.goal() == null ? "" : job.goal();
        String result = Texts.truncate(job.result() == null ? "" : job.result(), 4000);
        String outcome = Texts.truncate(goal + " => " + result, 400);
        return "TASK_OUTCOME: " + outcome + "\n\n"
                + "GOAL:\n" + goal + "\n\n"
                + "RESULT:\n" + result + "\n\n"
                + "TASK_ID: " + nullSafe(job.taskId()) + "\n"
                + "CONVERSATION_ID: " + nullSafe(job.conversationId());
    }

    private void emitExtracted(MemoryJob job, List<String> memoryIds) {
        PlatformEventService service = eventService.getIfAvailable();
        if (service == null) {
            return;
        }
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put(EventPayloadKeys.TASK_ID, job.taskId());
        payload.put("jobId", job.jobId());
        payload.put("memoryIds", memoryIds);
        payload.put("count", memoryIds.size());
        try {
            service.emit(job.userId(), job.botId(), job.taskId(), null, null, null,
                            PlatformEventType.MEMORY_EXTRACTED, payload)
                    .subscribeOn(Schedulers.boundedElastic())
                    .subscribe(event -> {
                    }, error -> log.debug("MEMORY_EXTRACTED event emission failed: {}", error.toString()));
        } catch (RuntimeException error) {
            log.debug("MEMORY_EXTRACTED event emission failed: {}", error.toString());
        }
    }

    private static MemoryType parseType(String value) {
        if (value == null || value.isBlank()) {
            return MemoryType.EPISODE;
        }
        try {
            return MemoryType.valueOf(value.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException error) {
            return MemoryType.EPISODE;
        }
    }

    private static MemoryLayer parseLayer(String value, MemoryType type) {
        if (value != null && !value.isBlank()) {
            try {
                return MemoryLayer.valueOf(value.trim().toUpperCase(Locale.ROOT));
            } catch (IllegalArgumentException ignored) {
                // fall through to the type based default
            }
        }
        return switch (type) {
            case EPISODE, EXPERIENCE -> MemoryLayer.EPISODIC;
            case PREFERENCE, FACT, PROJECT_CONTEXT, PROCEDURE -> MemoryLayer.SEMANTIC;
        };
    }

    private static String contentHash(String content) {
        return MemoryLifecycle.contentHash(content);
    }

    private static String nullSafe(String value) {
        return value == null ? "" : value;
    }

    private record MemoryCandidate(MemoryType type, MemoryLayer layer, String content, double importance,
            List<String> tags) {
    }
}
