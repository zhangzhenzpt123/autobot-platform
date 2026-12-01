package com.example.grokbot.memory;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.example.grokbot.common.enums.MemoryLayer;
import com.example.grokbot.common.enums.MemoryType;
import com.example.grokbot.infrastructure.persistence.DocumentStore;
import com.example.grokbot.infrastructure.persistence.InMemoryDocumentStore;
import com.example.grokbot.memory.config.MemoryProperties;
import com.example.grokbot.memory.domain.AgentMemory;
import com.example.grokbot.memory.domain.MemoryQuery;
import com.example.grokbot.memory.domain.MemoryScope;
import com.example.grokbot.memory.domain.MemoryWriteCommand;
import com.example.grokbot.memory.embedding.HashingEmbeddingModel;
import com.example.grokbot.memory.embedding.InMemoryVectorStore;
import com.example.grokbot.memory.repository.DocumentMemoryRepository;
import com.example.grokbot.memory.service.DefaultMemoryService;
import com.example.grokbot.memory.working.InMemoryWorkingMemoryStore;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import reactor.test.StepVerifier;

class DefaultMemoryServiceTest {

    private static final String USER = "user-1";
    private static final String BOT = "bot-1";

    private final DocumentStore store = new InMemoryDocumentStore();
    private final DocumentMemoryRepository repository = new DocumentMemoryRepository(store);
    private final HashingEmbeddingModel embeddingModel = new HashingEmbeddingModel(512);
    private final InMemoryVectorStore vectorStore = new InMemoryVectorStore();
    private final InMemoryWorkingMemoryStore workingMemory = new InMemoryWorkingMemoryStore(50,
            Duration.ofHours(12));
    private final MemoryProperties properties = new MemoryProperties();
    private final DefaultMemoryService service = new DefaultMemoryService(repository, embeddingModel,
            vectorStore, workingMemory, properties);

    @Test
    void recallRanksHighImportanceFirstForBlankQuery() {
        remember(MemoryType.PREFERENCE, MemoryLayer.SEMANTIC,
                "User prefers concise weekly reports with charts", 0.95);
        remember(MemoryType.FACT, MemoryLayer.SEMANTIC,
                "The office coffee machine is on floor 2", 0.1);

        StepVerifier.create(service.recall(query("")))
                .assertNext(memories -> {
                    assertEquals(2, memories.size());
                    assertEquals(MemoryType.PREFERENCE, memories.get(0).type());
                    assertTrue(memories.get(0).importance() > memories.get(1).importance());
                })
                .verifyComplete();
    }

    @Test
    void renderContextProducesLabelledPromptBlock() {
        remember(MemoryType.PREFERENCE, MemoryLayer.SEMANTIC,
                "User prefers concise weekly reports with charts", 0.95);

        StepVerifier.create(service.renderContext(query("")))
                .assertNext(block -> {
                    assertTrue(block.startsWith("## Long-term memory"), block);
                    assertTrue(block.contains("[PREFERENCE|L3|importance=0.95]"), block);
                })
                .verifyComplete();
    }

    @Test
    void recallCompressesToCharacterBudget() {
        String longContent = "important context ".repeat(30);
        remember(MemoryType.FACT, MemoryLayer.SEMANTIC, longContent, 0.9);

        MemoryQuery compressedQuery = new MemoryQuery(USER, BOT, null, null, "", null, null, 0.0, 5, 60);
        StepVerifier.create(service.recall(compressedQuery))
                .assertNext(memories -> {
                    assertEquals(1, memories.size());
                    assertTrue(memories.get(0).content().length() <= 60,
                            "content should respect the char budget");
                })
                .verifyComplete();
    }

    @Test
    void workingMemoryIsIncludedAndLabelledL1() {
        Instant now = Instant.now();
        AgentMemory working = new AgentMemory("mem-working", USER, BOT, null, "conv-1", null,
                MemoryType.EPISODE, MemoryLayer.WORKING, "Current task: prepare the board deck", null,
                Map.of(), List.of(), 0.4, 0, null, now, now);
        StepVerifier.create(workingMemory.put(working)).verifyComplete();

        MemoryQuery query = new MemoryQuery(USER, BOT, null, "conv-1", "board deck", null, null, 0.0,
                10, 4000);
        StepVerifier.create(service.recall(query))
                .assertNext(memories -> {
                    assertTrue(memories.stream()
                            .anyMatch(memory -> "mem-working".equals(memory.memoryId())));
                    assertEquals(MemoryLayer.WORKING, memories.get(0).layer());
                })
                .verifyComplete();

        StepVerifier.create(service.renderContext(query))
                .assertNext(block -> assertTrue(block.contains("[EPISODE|L1|"), block))
                .verifyComplete();
    }

    @Test
    void longTermMemoryIsCrossConversationWhileWorkingMemoryIsScoped() {
        remember(MemoryType.PREFERENCE, MemoryLayer.SEMANTIC,
                "User prefers concise weekly reports with charts", 0.95);
        Instant now = Instant.now();
        AgentMemory working = new AgentMemory("mem-working-conv2", USER, BOT, null, "conv-2", null,
                MemoryType.EPISODE, MemoryLayer.WORKING, "Current task: prepare the board deck", null,
                Map.of(), List.of(), 0.4, 0, null, now, now);
        StepVerifier.create(workingMemory.put(working)).verifyComplete();

        MemoryQuery sameConversation = MemoryQuery.forConversation(USER, BOT, "conv-2",
                "weekly report");
        StepVerifier.create(service.recall(sameConversation))
                .assertNext(memories -> {
                    assertTrue(memories.stream().anyMatch(memory -> "mem-working-conv2"
                            .equals(memory.memoryId())), "current conversation L1 must be recalled");
                    assertTrue(memories.stream().anyMatch(memory -> memory.content()
                            .contains("weekly reports")), "long term memory must stay visible");
                })
                .verifyComplete();

        MemoryQuery otherConversation = MemoryQuery.forConversation(USER, BOT, "conv-3",
                "weekly report");
        StepVerifier.create(service.recall(otherConversation))
                .assertNext(memories -> {
                    assertTrue(memories.stream().noneMatch(memory -> "mem-working-conv2"
                            .equals(memory.memoryId())), "another conversation's L1 must not leak");
                    assertTrue(memories.stream().anyMatch(memory -> memory.content()
                            .contains("weekly reports")), "long term memory is cross conversation");
                })
                .verifyComplete();
    }

    @Test
    void duplicateWritesMergeIntoOneMemory() {
        remember(MemoryType.FACT, MemoryLayer.SEMANTIC, "Project uses Spring Boot", 0.5);
        remember(MemoryType.FACT, MemoryLayer.SEMANTIC, "Project uses Spring Boot", 0.9);

        StepVerifier.create(service.list(USER, BOT, 10, 0))
                .assertNext(memories -> {
                    assertEquals(1, memories.size());
                    assertEquals(0.9, memories.get(0).importance(), 1e-9);
                    assertEquals("Project uses Spring Boot", memories.get(0).content());
                    assertTrue(memories.get(0).metadata().containsKey("lastConfirmedAt"));
                    assertTrue(memories.get(0).metadata().containsKey("contentHash"));
                })
                .verifyComplete();
    }

    @Test
    void fuzzyMergeCollapsesWhitespaceAndNearIdenticalParaphrases() {
        String first = rememberWith(USER, BOT, MemoryType.FACT, MemoryLayer.SEMANTIC,
                "Project uses Spring Boot", 0.6, Map.of());
        String second = rememberWith(USER, BOT, MemoryType.FACT, MemoryLayer.SEMANTIC,
                "Project uses  Spring  Boot", 0.8, Map.of());

        assertEquals(first, second);
        StepVerifier.create(service.list(USER, BOT, 10, 0))
                .assertNext(memories -> {
                    assertEquals(1, memories.size());
                    assertEquals(0.8, memories.get(0).importance(), 1e-9);
                })
                .verifyComplete();
    }

    @Test
    void expiredMemoriesAreExcludedAndPinnedMemoriesIgnoreImportanceThreshold() {
        Instant now = Instant.now();
        rememberWith(USER, BOT, MemoryType.FACT, MemoryLayer.SEMANTIC,
                "Temporary export path is /tmp/old", 0.9,
                Map.of("validUntil", now.minusSeconds(60).toString()));
        String pinnedId = rememberWith(USER, BOT, MemoryType.PREFERENCE, MemoryLayer.SEMANTIC,
                "Always reply in Chinese", 0.1, Map.of("pinned", true));
        rememberWith(USER, BOT, MemoryType.FACT, MemoryLayer.SEMANTIC,
                "Low value trivia", 0.1, Map.of());

        MemoryQuery strict = new MemoryQuery(USER, BOT, null, null, "", null, null, 0.8, 10, 4000);
        StepVerifier.create(service.recall(strict))
                .assertNext(memories -> {
                    assertEquals(1, memories.size());
                    assertEquals(pinnedId, memories.get(0).memoryId());
                })
                .verifyComplete();
    }

    @Test
    void crossConversationEpisodesAreLocalByDefaultAndOptIn() {
        service.remember(new MemoryWriteCommand(USER, BOT, null, "conv-B", null,
                MemoryType.EPISODE, MemoryLayer.EPISODIC,
                "BPMN leave approval diagram from another conversation", null,
                List.of("episode"), Map.of(), 0.9, "test")).block();

        MemoryQuery query = MemoryQuery.forConversation(USER, BOT, "conv-A",
                "BPMN leave approval diagram");
        StepVerifier.create(service.recall(query))
                .assertNext(memories -> assertTrue(memories.stream().noneMatch(memory -> memory
                        .content().contains("BPMN leave approval"))))
                .verifyComplete();

        properties.getRecall().setCrossConversationEpisodes(true);
        StepVerifier.create(service.recall(query))
                .assertNext(memories -> assertTrue(memories.stream().anyMatch(memory -> memory
                        .content().contains("BPMN leave approval"))))
                .verifyComplete();
    }

    @Test
    void workingMemoryFromAnotherConversationIsNeverRecalled() {
        service.remember(new MemoryWriteCommand(USER, BOT, null, "conv-A", null,
                MemoryType.EPISODE, MemoryLayer.WORKING, "conversation A working fact", null,
                List.of("working"), Map.of(), 0.5, "test")).block();
        service.remember(new MemoryWriteCommand(USER, BOT, null, "conv-B", null,
                MemoryType.EPISODE, MemoryLayer.WORKING, "conversation B working secret", null,
                List.of("working"), Map.of(), 0.5, "test")).block();

        MemoryQuery query = MemoryQuery.forConversation(USER, BOT, "conv-A",
                "conversation working fact");
        StepVerifier.create(service.recall(query))
                .assertNext(memories -> {
                    assertTrue(memories.stream().anyMatch(memory -> memory.content()
                            .contains("conversation A working fact")));
                    assertTrue(memories.stream().noneMatch(memory -> memory.content()
                            .contains("conversation B working secret")),
                            "another conversation's L1 must never leak: " + memories);
                })
                .verifyComplete();
    }

    @Test
    void forgetByIdRemovesDocumentVectorAndPinCanBeUpdated() {
        String memoryId = rememberWith(USER, BOT, MemoryType.FACT, MemoryLayer.SEMANTIC,
                "Project uses Spring Boot", 0.7, Map.of());
        StepVerifier.create(service.setPinned(USER, memoryId, true))
                .assertNext(memory -> assertTrue((Boolean) memory.metadata().get("pinned")))
                .verifyComplete();

        StepVerifier.create(service.forgetById(USER, memoryId)).verifyComplete();
        StepVerifier.create(service.list(USER, BOT, 10, 0))
                .assertNext(List::isEmpty)
                .verifyComplete();
        StepVerifier.create(vectorStore.count()).expectNext(0L).verifyComplete();
    }

    @Test
    void mmrDropsNearDuplicatesAndKeepsComplementaryMemories() {
        properties.getRanking().setMmrLambda(0.5);
        properties.getRanking().setDedupeThreshold(0.6);
        remember(MemoryType.PREFERENCE, MemoryLayer.SEMANTIC,
                "User prefers concise weekly reports with charts", 0.9);
        remember(MemoryType.PREFERENCE, MemoryLayer.SEMANTIC,
                "User prefers concise weekly reports with graphs", 0.9);
        remember(MemoryType.PREFERENCE, MemoryLayer.SEMANTIC,
                "User prefers concise weekly reports with tables", 0.9);
        remember(MemoryType.FACT, MemoryLayer.SEMANTIC,
                "The office coffee machine is on floor 2", 0.2);

        MemoryQuery query = new MemoryQuery(USER, BOT, null, null, "weekly reports", null, null, 0.0,
                2, 4000);
        StepVerifier.create(service.recall(query))
                .assertNext(memories -> {
                    assertEquals(2, memories.size());
                    long weekly = memories.stream()
                            .filter(memory -> memory.content().contains("weekly")).count();
                    long coffee = memories.stream()
                            .filter(memory -> memory.content().contains("coffee")).count();
                    assertEquals(1, weekly);
                    assertEquals(1, coffee);
                })
                .verifyComplete();
    }

    @Test
    void forgetByScopeDeletesDocumentsAndVectors() {
        remember(MemoryType.FACT, MemoryLayer.SEMANTIC, "Project uses Spring Boot", 0.7);
        StepVerifier.create(vectorStore.count()).expectNext(1L).verifyComplete();

        StepVerifier.create(service.forgetByScope(new MemoryScope(USER, BOT, null))).verifyComplete();

        StepVerifier.create(service.recall(query(""))).assertNext(List::isEmpty).verifyComplete();
        StepVerifier.create(vectorStore.count()).expectNext(0L).verifyComplete();
    }

    @Test
    void recallIsTenantIsolated() {
        remember(MemoryType.FACT, MemoryLayer.SEMANTIC, "Secret tenant one knowledge", 0.8);
        MemoryQuery otherTenant = new MemoryQuery("user-2", BOT, null, null, "Secret tenant one", null,
                null, 0.0, 10, 4000);
        StepVerifier.create(service.recall(otherTenant)).assertNext(List::isEmpty).verifyComplete();
        StepVerifier.create(service.recall(query("Secret tenant one")))
                .assertNext(memories -> assertFalse(memories.isEmpty()))
                .verifyComplete();
    }

    private void remember(MemoryType type, MemoryLayer layer, String content, double importance) {
        rememberWith(USER, BOT, type, layer, content, importance, Map.of());
    }

    private String rememberWith(String userId, String botId, MemoryType type, MemoryLayer layer,
            String content, double importance, Map<String, Object> metadata) {
        MemoryWriteCommand command = new MemoryWriteCommand(userId, botId, null, "conv-1", "task-1",
                type, layer, content, null, List.of("test"), metadata, importance, "test");
        return service.rememberAndReturn(command).block().memoryId();
    }

    private MemoryQuery query(String text) {
        return new MemoryQuery(USER, BOT, null, null, text, null, null, 0.0, 10, 4000);
    }
}
