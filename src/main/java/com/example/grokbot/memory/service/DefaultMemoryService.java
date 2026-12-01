package com.example.grokbot.memory.service;

import com.example.grokbot.common.enums.MemoryLayer;
import com.example.grokbot.common.error.InvalidRequestException;
import com.example.grokbot.common.error.NotFoundException;
import com.example.grokbot.common.util.Ids;
import com.example.grokbot.common.util.Texts;
import com.example.grokbot.memory.MemoryWriteService;
import com.example.grokbot.memory.config.MemoryProperties;
import com.example.grokbot.memory.domain.AgentMemory;
import com.example.grokbot.memory.domain.MemoryLifecycle;
import com.example.grokbot.memory.domain.MemoryQuery;
import com.example.grokbot.memory.domain.MemoryScope;
import com.example.grokbot.memory.domain.MemoryWriteCommand;
import com.example.grokbot.memory.embedding.EmbeddingModel;
import com.example.grokbot.memory.embedding.VectorStore;
import com.example.grokbot.memory.recall.KeywordSimilarity;
import com.example.grokbot.memory.recall.MemoryContextRenderer;
import com.example.grokbot.memory.recall.MemoryDiversity;
import com.example.grokbot.memory.recall.MemoryRanker;
import com.example.grokbot.memory.repository.MemoryRepository;
import com.example.grokbot.memory.working.WorkingMemoryStore;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;

/**
 * Default memory engine: recall combines L1 working memory, vector similarity search and a
 * keyword/recent repository fallback, then ranks by importance + similarity + recency and
 * compresses the result to the query character budget. Writes persist first and index embeddings
 * on the bounded elastic scheduler so the agent/SSE path is never blocked.
 */
@Service
public class DefaultMemoryService implements MemoryWriteService {

    private static final Logger log = LoggerFactory.getLogger(DefaultMemoryService.class);
    private static final int MAX_CANDIDATES = 200;

    private final MemoryRepository repository;
    private final EmbeddingModel embeddingModel;
    private final VectorStore vectorStore;
    private final WorkingMemoryStore workingMemoryStore;
    private final MemoryProperties properties;
    private final MemoryRanker ranker = new MemoryRanker();
    private final MemoryContextRenderer renderer = new MemoryContextRenderer();

    public DefaultMemoryService(MemoryRepository repository, EmbeddingModel embeddingModel,
            VectorStore vectorStore, WorkingMemoryStore workingMemoryStore, MemoryProperties properties) {
        this.repository = repository;
        this.embeddingModel = embeddingModel;
        this.vectorStore = vectorStore;
        this.workingMemoryStore = workingMemoryStore;
        this.properties = properties;
    }

    @Override
    public Mono<List<AgentMemory>> recall(MemoryQuery query) {
        return Mono.defer(() -> {
            if (query == null || query.userId() == null || query.userId().isBlank()) {
                return Mono.error(new InvalidRequestException("userId is required for memory recall"));
            }
            int multiplier = Math.max(1, properties.getRanking().getCandidateMultiplier());
            int candidateLimit = Math.min(MAX_CANDIDATES, Math.max(query.limit() * multiplier, query.limit()));

            Mono<List<AgentMemory>> working = query.conversationId() == null
                    || query.conversationId().isBlank()
                            ? Mono.just(List.of())
                            : workingMemoryStore
                                    .recent(query.userId(), query.botId(), query.conversationId(), query.limit())
                                    .onErrorResume(error -> Mono.just(List.of()));

            Mono<List<AgentMemory>> stored = repository.find(query, candidateLimit)
                    .collectList()
                    .onErrorResume(error -> {
                        log.warn("Repository memory recall failed, continuing with working memory: {}",
                                error.toString());
                        return Mono.just(List.of());
                    });

            // Lexical widening: the vector index (or the recent repository page) may miss an older
            // memory that shares exact keywords. Scan a bounded recent slice and score it lexically.
            Mono<List<AgentMemory>> lexical = lexicalCandidates(query);

            Mono<Map<String, Double>> similarities = similarityScores(query, candidateLimit);

            return Mono.zip(working, stored, lexical, similarities)
                    .flatMap(tuple -> hydrateVectorOnly(tuple.getT2(), tuple.getT3(), tuple.getT4())
                            .map(extra -> combineAndRank(query, tuple.getT1(), tuple.getT2(),
                                    tuple.getT3(), extra, tuple.getT4())))
                    .subscribeOn(Schedulers.boundedElastic());
        });
    }

    private Mono<List<AgentMemory>> lexicalCandidates(MemoryQuery query) {
        if (Texts.isBlank(query.text())) {
            return Mono.just(List.of());
        }
        int scan = properties.getRanking().getLexicalScan();
        if (scan <= 0) {
            return Mono.just(List.of());
        }
        return repository.findByScope(query.userId(), query.botId(), scan, 0)
                // L1 is conversation scoped and already loaded from the working store. Scanning
                // persisted L1 rows here would leak other conversations' working memory into the
                // current prompt (the exact contamination this filter prevents).
                .filter(memory -> memory.layer() != MemoryLayer.WORKING)
                .collectList()
                .onErrorResume(error -> {
                    log.debug("Lexical memory scan failed: {}", error.toString());
                    return Mono.just(List.of());
                });
    }

    @Override
    public Mono<Void> remember(MemoryWriteCommand command) {
        return rememberAndReturn(command).then();
    }

    @Override
    public Mono<AgentMemory> rememberAndReturn(MemoryWriteCommand command) {
        return Mono.defer(() -> {
            if (command == null || command.userId() == null || command.userId().isBlank()) {
                return Mono.error(new InvalidRequestException("userId is required to remember a memory"));
            }
            if (command.content() == null || command.content().isBlank()) {
                return Mono.error(new InvalidRequestException("memory content must not be blank"));
            }
            Instant now = Instant.now();
            Map<String, Object> metadata = MemoryLifecycle.normalize(command.metadata(),
                    command.importance(), command.source(), command.content(), now);
            String contentHash = String.valueOf(metadata.get(MemoryLifecycle.CONTENT_HASH));
            return repository.findByContentHash(command.userId(), command.botId(), command.layer(),
                            command.conversationId(), contentHash)
                    .flatMap(existing -> mergeIntoExisting(existing, command, metadata, now))
                    .switchIfEmpty(Mono.defer(() -> fuzzyMerge(command, metadata, now)
                            .switchIfEmpty(Mono.defer(() -> createMemory(command, metadata, now)))));
        });
    }

    private Mono<AgentMemory> createMemory(MemoryWriteCommand command, Map<String, Object> metadata,
            Instant now) {
        AgentMemory memory = new AgentMemory(Ids.newId("mem"), command.userId(), command.botId(),
                command.projectId(), command.conversationId(), command.taskId(), command.type(),
                command.layer(), command.content(), command.summary(), metadata,
                command.tags(), command.importance(), 0, null, now, now);
        return repository.save(memory)
                .flatMap(saved -> Mono.when(storeWorkingMemory(saved), indexEmbedding(saved))
                        .thenReturn(saved));
    }

    /**
     * Duplicate write: the same fact is confirmed again. Reuse the memory id, keep the highest
     * importance/confidence and refresh {@code lastConfirmedAt} instead of polluting recall with
     * near-identical rows.
     */
    private Mono<AgentMemory> mergeIntoExisting(AgentMemory existing, MemoryWriteCommand command,
            Map<String, Object> incomingMetadata, Instant now) {
        Map<String, Object> metadata = MemoryLifecycle.mergeMetadata(existing.metadata(),
                incomingMetadata, now);
        if (!existing.content().equals(command.content())) {
            // Keep the superseded phrasing for audit/conflict review instead of silently losing it.
            metadata.put("previousContent", existing.content());
            metadata.put("supersededAt", now.toString());
        }
        List<String> tags = union(existing.tags(), command.tags());
        double importance = Math.min(1.0, Math.max(existing.importance(), command.importance()));
        String conversationId = Texts.isBlank(command.conversationId())
                ? existing.conversationId() : command.conversationId();
        AgentMemory merged = new AgentMemory(existing.memoryId(), existing.userId(), existing.botId(),
                existing.projectId(), conversationId, existing.taskId(), existing.type(),
                existing.layer(), command.content(), existing.summary(), metadata, tags, importance,
                existing.accessCount(), existing.lastAccessedAt(), existing.createdAt(), now);
        return repository.save(merged)
                .flatMap(saved -> Mono.when(storeWorkingMemory(saved), indexEmbedding(saved))
                        .thenReturn(saved));
    }

    private static List<String> union(List<String> left, List<String> right) {
        java.util.LinkedHashSet<String> values = new java.util.LinkedHashSet<>();
        if (left != null) {
            values.addAll(left);
        }
        if (right != null) {
            values.addAll(right);
        }
        return List.copyOf(values);
    }

    /**
     * Near-duplicate merge for paraphrases: exact content hashes miss changes such as extra
     * whitespace or a reworded sentence. Only non-L1, non-artifact layers are scanned so the chat
     * write path stays cheap and deliverable version references are never collapsed.
     */
    private Mono<AgentMemory> fuzzyMerge(MemoryWriteCommand command, Map<String, Object> metadata,
            Instant now) {
        MemoryProperties.Merge merge = properties.getMerge();
        if (merge == null || !merge.isEnabled() || command.layer() == MemoryLayer.WORKING
                || command.layer() == MemoryLayer.ARTIFACT || merge.getScan() <= 0) {
            return Mono.empty();
        }
        double threshold = Math.max(0.5, Math.min(1.0, merge.getThreshold()));
        return repository.findByScope(command.userId(), command.botId(), merge.getScan(), 0)
                .filter(candidate -> candidate.memoryId() != null
                        && candidate.layer() == command.layer()
                        && candidate.type() == command.type()
                        && !MemoryLifecycle.isExpired(candidate, now))
                .map(candidate -> new FuzzyCandidate(candidate,
                        KeywordSimilarity.score(command.content(), candidate.content())))
                .filter(candidate -> candidate.score() >= threshold)
                .sort(Comparator.comparingDouble(FuzzyCandidate::score).reversed()
                        .thenComparing(candidate -> candidate.memory().importance(),
                                Comparator.reverseOrder()))
                .next()
                .flatMap(candidate -> mergeIntoExisting(candidate.memory(), command, metadata, now));
    }

    private record FuzzyCandidate(AgentMemory memory, double score) {
    }

    @Override
    public Mono<AgentMemory> get(String userId, String memoryId) {
        if (Texts.isBlank(userId) || Texts.isBlank(memoryId)) {
            return Mono.error(new InvalidRequestException("userId and memoryId are required"));
        }
        return repository.findById(memoryId)
                .filter(memory -> userId.equals(memory.userId()))
                .switchIfEmpty(Mono.error(new NotFoundException("memory", memoryId)));
    }

    @Override
    public Mono<List<AgentMemory>> list(String userId, String botId, int limit, int offset) {
        if (Texts.isBlank(userId)) {
            return Mono.error(new InvalidRequestException("userId is required to list memories"));
        }
        int effectiveLimit = limit <= 0 ? 50 : Math.min(limit, 200);
        return repository.findByScope(userId, botId, effectiveLimit, Math.max(0, offset))
                .collectList();
    }

    @Override
    public Mono<Void> forgetById(String userId, String memoryId) {
        return get(userId, memoryId).flatMap(memory -> repository.deleteById(userId, memoryId)
                .then(vectorStore.deleteByFilter(Map.of("memoryId", memoryId))
                        .onErrorResume(error -> {
                            log.debug("Vector delete failed for memory {}: {}", memoryId,
                                    error.toString());
                            return Mono.empty();
                        }))
                .then(workingMemoryStore.remove(userId, memory.botId(), memory.conversationId(),
                                memoryId)
                        .onErrorResume(error -> Mono.empty())))
                .then();
    }

    @Override
    public Mono<AgentMemory> setPinned(String userId, String memoryId, boolean pinned) {
        return get(userId, memoryId).flatMap(memory -> {
            Instant now = Instant.now();
            Map<String, Object> metadata = new LinkedHashMap<>(memory.metadata());
            metadata.put(MemoryLifecycle.PINNED, pinned);
            metadata.put(MemoryLifecycle.LAST_CONFIRMED_AT, now.toString());
            AgentMemory updated = new AgentMemory(memory.memoryId(), memory.userId(), memory.botId(),
                    memory.projectId(), memory.conversationId(), memory.taskId(), memory.type(),
                    memory.layer(), memory.content(), memory.summary(), metadata, memory.tags(),
                    memory.importance(), memory.accessCount(), memory.lastAccessedAt(),
                    memory.createdAt(), now);
            return repository.save(updated);
        });
    }

    @Override
    public Mono<Void> forgetByScope(MemoryScope scope) {
        return Mono.defer(() -> {
            if (scope == null || scope.userId() == null || scope.userId().isBlank()) {
                return Mono.error(new InvalidRequestException("userId is required to forget memories"));
            }
            Mono<Long> deleted = repository.deleteByScope(scope.userId(), scope.botId(), scope.projectId());
            Mono<Void> vectorsDeleted = vectorStore.deleteByFilter(vectorFilter(scope.userId(),
                    scope.botId(), scope.projectId()))
                    .onErrorResume(error -> {
                        log.warn("Vector deletion failed while forgetting memories: {}", error.toString());
                        return Mono.empty();
                    });
            Mono<Void> workingCleared = workingMemoryStore
                    .clear(scope.userId(), scope.botId(), null)
                    .onErrorResume(error -> Mono.empty());
            return Mono.when(deleted, vectorsDeleted, workingCleared).then();
        }).subscribeOn(Schedulers.boundedElastic());
    }

    @Override
    public Mono<String> renderContext(MemoryQuery query) {
        return recall(query).map(renderer::render);
    }

    private Mono<List<AgentMemory>> hydrateVectorOnly(List<AgentMemory> stored,
            List<AgentMemory> lexical, Map<String, Double> vectorSimilarities) {
        if (vectorSimilarities.isEmpty()) {
            return Mono.just(List.of());
        }
        Set<String> known = new java.util.HashSet<>();
        for (AgentMemory memory : stored) {
            known.add(memory.memoryId());
        }
        for (AgentMemory memory : lexical) {
            known.add(memory.memoryId());
        }
        List<String> missing = vectorSimilarities.keySet().stream()
                .filter(id -> id != null && !known.contains(id))
                .limit(MAX_CANDIDATES)
                .toList();
        if (missing.isEmpty()) {
            return Mono.just(List.of());
        }
        return Flux.fromIterable(missing)
                .flatMap(id -> repository.findById(id).onErrorResume(error -> Mono.empty()))
                .collectList();
    }

    private List<AgentMemory> combineAndRank(MemoryQuery query, List<AgentMemory> working,
            List<AgentMemory> stored, List<AgentMemory> lexical, List<AgentMemory> extra,
            Map<String, Double> vectorSimilarities) {
        Map<String, AgentMemory> byId = new LinkedHashMap<>();
        addAll(byId, working);
        addAll(byId, stored);
        addAll(byId, lexical);
        addAll(byId, extra);
        if (byId.isEmpty()) {
            return List.of();
        }
        Map<String, Double> similarities = new HashMap<>(vectorSimilarities);
        for (AgentMemory memory : byId.values()) {
            similarities.computeIfAbsent(memory.memoryId(),
                    id -> KeywordSimilarity.score(query.text(), memory.content()));
        }
        List<AgentMemory> candidates = new ArrayList<>();
        for (AgentMemory memory : byId.values()) {
            if (accepted(query, memory)) {
                candidates.add(memory);
            }
        }
        int rankLimit = Math.min(MAX_CANDIDATES, Math.max(query.limit() * 2, query.limit()));
        List<MemoryRanker.Scored> ranked = ranker.rank(candidates, similarities, Instant.now(),
                MemoryRanker.Weights.from(properties.getRanking()), rankLimit);
        if (ranked.isEmpty()) {
            return List.of();
        }
        List<MemoryRanker.Scored> selected = properties.getRanking().isMmrEnabled()
                ? MemoryDiversity.select(ranked, query.limit(),
                        properties.getRanking().getMmrLambda(),
                        properties.getRanking().getDedupeThreshold())
                : ranked.subList(0, Math.min(query.limit(), ranked.size()));
        // Compress while iterating so a skipped/blank snippet can never shift the ranked order
        // (the previous index based mapping attached the wrong memory to the wrong snippet).
        List<AgentMemory> result = new ArrayList<>();
        int used = 0;
        for (MemoryRanker.Scored scored : selected) {
            String snippet = oneLine(scored.memory().content());
            if (snippet.isBlank()) {
                continue;
            }
            int remaining = query.charBudget() - used;
            if (remaining < 24) {
                break;
            }
            String compressed = Texts.truncate(snippet, remaining);
            result.add(withContent(scored.memory(), compressed));
            used += compressed.length();
        }
        touchAsync(result);
        return List.copyOf(result);
    }

    private boolean accepted(MemoryQuery query, AgentMemory memory) {
        if (memory == null || memory.memoryId() == null) {
            return false;
        }
        Instant now = Instant.now();
        if (MemoryLifecycle.isExpired(memory, now) || !MemoryLifecycle.isEffective(memory, now)) {
            return false;
        }
        // L1 is only valid inside its own conversation. Even if a caller/vector/lexical path
        // returns a persisted L1 row, never leak another conversation's working memory.
        if (memory.layer() == MemoryLayer.WORKING) {
            return query.conversationId() != null && !query.conversationId().isBlank()
                    && query.conversationId().equals(memory.conversationId());
        }
        if (query.layers() != null && !query.layers().isEmpty() && !query.layers().contains(memory.layer())) {
            return false;
        }
        if (query.types() != null && !query.types().isEmpty() && !query.types().contains(memory.type())) {
            return false;
        }
        // Pinned memories are explicit user intent and survive all recall filters.
        if (MemoryLifecycle.isPinned(memory)) {
            return true;
        }
        // Episodic outcomes and artifact references are conversation-local by default. Sharing
        // them across conversations lets an unrelated task ("BPMN leave approval") steer a current
        // request ("Tokyo travel mind map"), which is exactly the context contamination observed
        // in practice. Semantic facts/preferences remain cross-conversation.
        if (query.conversationId() != null && !query.conversationId().isBlank()) {
            boolean sameConversation = query.conversationId().equals(memory.conversationId());
            if (!sameConversation && memory.layer() == MemoryLayer.EPISODIC
                    && !properties.getRecall().isCrossConversationEpisodes()) {
                return false;
            }
            if (!sameConversation && memory.layer() == MemoryLayer.ARTIFACT
                    && !properties.getRecall().isCrossConversationArtifacts()) {
                return false;
            }
        }
        return memory.importance() + 1e-9 >= query.minImportance();
    }

    private Mono<Map<String, Double>> similarityScores(MemoryQuery query, int candidateLimit) {
        if (query.text() == null || query.text().isBlank()) {
            return Mono.just(Map.of());
        }
        return embeddingModel.embed(query.text())
                .flatMapMany(vector -> vectorStore.search(vector, candidateLimit,
                        vectorFilter(query.userId(), query.botId(), query.projectId())))
                .collectMap(VectorStore.VectorMatch::id, VectorStore.VectorMatch::score)
                .onErrorResume(error -> {
                    log.warn("Vector similarity search failed, falling back to keyword scoring: {}",
                            error.toString());
                    return Mono.just(Map.of());
                })
                .subscribeOn(Schedulers.boundedElastic());
    }

    private Mono<Void> storeWorkingMemory(AgentMemory memory) {
        if (memory.layer() != MemoryLayer.WORKING) {
            return Mono.empty();
        }
        return workingMemoryStore.put(memory).onErrorResume(error -> {
            log.debug("Working memory write failed: {}", error.toString());
            return Mono.empty();
        });
    }

    private Mono<Void> indexEmbedding(AgentMemory memory) {
        String text = memory.summary() == null || memory.summary().isBlank()
                ? memory.content() : memory.content() + "\n" + memory.summary();
        return embeddingModel.embed(text)
                .flatMap(vector -> vectorStore.upsert(new VectorStore.VectorRecord(memory.memoryId(),
                        vector, vectorMetadata(memory))))
                .onErrorResume(error -> {
                    log.warn("Embedding indexing failed for memory {}: {}", memory.memoryId(),
                            error.toString());
                    return Mono.empty();
                })
                .then();
    }

    private Map<String, Object> vectorMetadata(AgentMemory memory) {
        Map<String, Object> metadata = new LinkedHashMap<>();
        putIfPresent(metadata, "userId", memory.userId());
        putIfPresent(metadata, "botId", memory.botId());
        putIfPresent(metadata, "projectId", memory.projectId());
        putIfPresent(metadata, "conversationId", memory.conversationId());
        putIfPresent(metadata, "taskId", memory.taskId());
        metadata.put("memoryId", memory.memoryId());
        metadata.put("type", memory.type() == null ? "FACT" : memory.type().name());
        metadata.put("layer", memory.layer() == null ? "SEMANTIC" : memory.layer().name());
        metadata.put("importance", memory.importance());
        metadata.put("confidence", MemoryLifecycle.confidence(memory, 1.0));
        metadata.put("pinned", MemoryLifecycle.isPinned(memory));
        return metadata;
    }

    private static void putIfPresent(Map<String, Object> target, String key, String value) {
        if (value != null && !value.isBlank()) {
            target.put(key, value);
        }
    }

    private static Map<String, Object> vectorFilter(String userId, String botId, String projectId) {
        Map<String, Object> filter = new LinkedHashMap<>();
        putIfPresent(filter, "userId", userId);
        putIfPresent(filter, "botId", botId);
        putIfPresent(filter, "projectId", projectId);
        return filter;
    }

    private void touchAsync(List<AgentMemory> memories) {
        if (memories.isEmpty()) {
            return;
        }
        Instant now = Instant.now();
        Flux.fromIterable(memories)
                .flatMap(memory -> repository.touch(memory.memoryId(), now)
                        .onErrorResume(error -> Mono.just(false)))
                .subscribeOn(Schedulers.boundedElastic())
                .subscribe(count -> {
                }, error -> log.debug("Memory access touch failed: {}", error.toString()));
    }

    private static void addAll(Map<String, AgentMemory> target, List<AgentMemory> memories) {
        if (memories == null) {
            return;
        }
        for (AgentMemory memory : memories) {
            if (memory != null && memory.memoryId() != null) {
                target.putIfAbsent(memory.memoryId(), memory);
            }
        }
    }

    private static AgentMemory withContent(AgentMemory memory, String content) {
        return new AgentMemory(memory.memoryId(), memory.userId(), memory.botId(), memory.projectId(),
                memory.conversationId(), memory.taskId(), memory.type(), memory.layer(), content,
                memory.summary(), memory.metadata(), memory.tags(), memory.importance(),
                memory.accessCount(), memory.lastAccessedAt(), memory.createdAt(), memory.updatedAt());
    }

    private static String oneLine(String content) {
        return content == null ? "" : content.replaceAll("\\s+", " ").strip();
    }
}
