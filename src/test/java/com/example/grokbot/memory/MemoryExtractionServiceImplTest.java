package com.example.grokbot.memory;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.example.grokbot.common.enums.MemoryLayer;
import com.example.grokbot.common.enums.MemoryType;
import com.example.grokbot.common.persistence.Collections;
import com.example.grokbot.infrastructure.persistence.DocumentStore;
import com.example.grokbot.infrastructure.persistence.InMemoryDocumentStore;
import com.example.grokbot.memory.MemoryExtractionService;
import com.example.grokbot.memory.MemoryWriteService;
import com.example.grokbot.memory.config.MemoryProperties;
import com.example.grokbot.memory.domain.AgentMemory;
import com.example.grokbot.memory.domain.MemoryJob;
import com.example.grokbot.memory.domain.MemoryQuery;
import com.example.grokbot.memory.domain.MemoryScope;
import com.example.grokbot.memory.domain.MemoryWriteCommand;
import com.example.grokbot.memory.embedding.HashingEmbeddingModel;
import com.example.grokbot.memory.embedding.InMemoryVectorStore;
import com.example.grokbot.memory.extraction.MemoryExtractionServiceImpl;
import com.example.grokbot.memory.repository.DocumentMemoryJobRepository;
import com.example.grokbot.memory.repository.DocumentMemoryRepository;
import com.example.grokbot.memory.repository.MemoryJobQueue;
import com.example.grokbot.memory.service.DefaultMemoryService;
import com.example.grokbot.memory.working.InMemoryWorkingMemoryStore;
import com.example.grokbot.tool.TestProviders;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;

class MemoryExtractionServiceImplTest {

    private static final String USER = "user-1";
    private static final String BOT = "bot-1";

    private DocumentStore store;
    private DocumentMemoryRepository repository;
    private DocumentMemoryJobRepository jobQueue;
    private DefaultMemoryService memoryService;
    private MemoryProperties properties;

    @BeforeEach
    void setUp() {
        store = new InMemoryDocumentStore();
        repository = new DocumentMemoryRepository(store);
        jobQueue = new DocumentMemoryJobRepository(store);
        memoryService = new DefaultMemoryService(repository, new HashingEmbeddingModel(512),
                new InMemoryVectorStore(), new InMemoryWorkingMemoryStore(50, Duration.ofHours(12)),
                new MemoryProperties());
        properties = new MemoryProperties();
        properties.getExtraction().setMaxAttempts(3);
        properties.getExtraction().setMaxMemoriesPerJob(8);
    }

    @Test
    void extractsDeterministicallyPersistsAndMarksJobDone() {
        MemoryExtractionServiceImpl service = service(memoryService);

        StepVerifier.create(service.submit(request())).verifyComplete();

        StepVerifier.create(service.processPending(10)).expectNext(1).verifyComplete();

        List<MemoryJob> jobs = jobs();
        assertEquals(1, jobs.size());
        MemoryJob job = jobs.get(0);
        assertEquals(MemoryJobQueue.STATUS_DONE, job.status());
        assertFalse(job.extractedMemoryIds().isEmpty(), "job should record extracted memory ids");

        List<AgentMemory> memories = memories();
        assertTrue(memories.stream().anyMatch(memory -> memory.type() == MemoryType.EPISODE
                && memory.content().contains("Prepare weekly account health report")),
                "expected an episode summarising goal + result: " + memories);
        assertTrue(memories.stream().anyMatch(memory -> memory.type() == MemoryType.PREFERENCE),
                "expected a detected user preference: " + memories);
        assertTrue(memories.stream().allMatch(memory -> USER.equals(memory.userId())),
                "extraction must stay in the tenant scope");
    }

    @Test
    void deduplicatesByContentHash() {
        MemoryExtractionServiceImpl service = service(memoryService);

        StepVerifier.create(service.submit(request())).verifyComplete();
        StepVerifier.create(service.processPending(10)).expectNext(1).verifyComplete();
        List<MemoryJob> firstJobs = jobs();
        assertFalse(firstJobs.get(0).extractedMemoryIds().isEmpty());

        StepVerifier.create(service.submit(request())).verifyComplete();
        StepVerifier.create(service.processPending(10)).expectNext(1).verifyComplete();

        List<MemoryJob> jobs = jobs();
        assertEquals(2, jobs.size());
        MemoryJob secondJob = jobs.stream()
                .filter(job -> job.status().equals(MemoryJobQueue.STATUS_DONE)
                        && job.extractedMemoryIds().isEmpty())
                .findFirst()
                .orElseThrow(() -> new AssertionError("expected a deduplicated job: " + jobs));
        assertEquals(0, secondJob.extractedMemoryIds().size());
    }

    @Test
    void retriesThenFailsAfterAttemptCap() {
        properties.getExtraction().setMaxAttempts(2);
        MemoryExtractionServiceImpl service = new MemoryExtractionServiceImpl(jobQueue,
                failingWriter(), repository, TestProviders.empty(), TestProviders.empty(), properties);

        StepVerifier.create(service.submit(request())).verifyComplete();
        StepVerifier.create(service.processPending(10)).expectNext(1).verifyComplete();

        MemoryJob requeued = jobs().get(0);
        assertEquals(MemoryJobQueue.STATUS_PENDING, requeued.status());
        assertEquals(1, requeued.attempts());

        StepVerifier.create(service.processPending(10)).expectNext(1).verifyComplete();

        MemoryJob failed = jobs().get(0);
        assertEquals(MemoryJobQueue.STATUS_FAILED, failed.status());
        assertEquals(2, failed.attempts());
        assertTrue(failed.error() != null && failed.error().contains("boom"), failed.error());
    }

    private MemoryExtractionServiceImpl service(MemoryWriteService writer) {
        return new MemoryExtractionServiceImpl(jobQueue, writer, repository,
                TestProviders.empty(), TestProviders.empty(), properties);
    }

    private MemoryExtractionService.MemoryExtractionRequest request() {
        return new MemoryExtractionService.MemoryExtractionRequest(USER, BOT, "conv-1", "task-1",
                "Prepare weekly account health report",
                "Report created and saved. I prefer concise weekly reports with charts.",
                Map.of("source", "test"));
    }

    private List<MemoryJob> jobs() {
        return store.find(Collections.MEMORY_JOBS, Map.of(), Map.of(), 0, 0, MemoryJob.class)
                .collectList()
                .blockOptional()
                .orElseThrow();
    }

    private List<AgentMemory> memories() {
        return store.find(Collections.BOT_MEMORIES, Map.of(), Map.of(), 0, 0, AgentMemory.class)
                .collectList()
                .blockOptional()
                .orElseThrow();
    }

    private static MemoryWriteService failingWriter() {
        return new MemoryWriteService() {
            @Override
            public Mono<AgentMemory> rememberAndReturn(MemoryWriteCommand command) {
                return Mono.error(new IllegalStateException("boom"));
            }

            @Override
            public Mono<Void> remember(MemoryWriteCommand command) {
                return Mono.error(new IllegalStateException("boom"));
            }

            @Override
            public Mono<List<AgentMemory>> recall(MemoryQuery query) {
                return Mono.just(List.of());
            }

            @Override
            public Mono<Void> forgetByScope(MemoryScope scope) {
                return Mono.empty();
            }

            @Override
            public Mono<String> renderContext(MemoryQuery query) {
                return Mono.just("");
            }
        };
    }
}
