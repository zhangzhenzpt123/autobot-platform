package com.example.grokbot.tool;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.example.grokbot.common.enums.RiskLevel;
import com.example.grokbot.infrastructure.persistence.InMemoryDocumentStore;
import com.example.grokbot.tool.domain.ToolCategory;
import com.example.grokbot.tool.domain.ToolDefinition;
import com.example.grokbot.tool.executor.ToolDefinitions;
import com.example.grokbot.tool.registry.DefaultToolRegistry;
import com.example.grokbot.tool.registry.DocumentToolRepository;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import reactor.test.StepVerifier;

class DefaultToolRegistryTest {

    private DefaultToolRegistry registry;

    @BeforeEach
    void setUp() {
        registry = new DefaultToolRegistry(new DocumentToolRepository(new InMemoryDocumentStore()));
    }

    @Test
    void registersListsAndFindsTools() {
        StepVerifier.create(registry.register(definition("memory.search", ToolCategory.MEMORY)))
                .verifyComplete();
        StepVerifier.create(registry.register(definition("shell.exec", ToolCategory.SHELL)))
                .verifyComplete();

        StepVerifier.create(registry.get("memory.search"))
                .assertNext(tool -> assertEquals("memory.search", tool.toolId()))
                .verifyComplete();

        StepVerifier.create(registry.list(new ToolRegistry.ToolQuery("SHELL", null, null)).collectList())
                .assertNext(tools -> {
                    assertEquals(1, tools.size());
                    assertEquals("shell.exec", tools.get(0).toolId());
                })
                .verifyComplete();

        StepVerifier.create(registry.list(new ToolRegistry.ToolQuery(null, null, null)).collectList())
                .assertNext(tools -> assertEquals(2, tools.size()))
                .verifyComplete();
    }

    @Test
    void setEnabledDisablesAndHidesTools() {
        StepVerifier.create(registry.register(definition("fs.write", ToolCategory.FILESYSTEM)))
                .verifyComplete();
        StepVerifier.create(registry.setEnabled("fs.write", false))
                .assertNext(tool -> assertEquals(false, tool.enabled()))
                .verifyComplete();
        StepVerifier.create(registry.list(new ToolRegistry.ToolQuery(null, null, false)).collectList())
                .assertNext(tools -> assertEquals(1, tools.size()))
                .verifyComplete();
        StepVerifier.create(registry.list(new ToolRegistry.ToolQuery(null, null, true)).collectList())
                .assertNext(List::isEmpty)
                .verifyComplete();
    }

    @Test
    void unregisterRemovesTool() {
        StepVerifier.create(registry.register(definition("http.fetch", ToolCategory.HTTP)))
                .verifyComplete();
        StepVerifier.create(registry.unregister("http.fetch")).verifyComplete();
        StepVerifier.create(registry.get("http.fetch")).verifyComplete();
        StepVerifier.create(registry.list(new ToolRegistry.ToolQuery(null, null, null))).verifyComplete();
    }

    private ToolDefinition definition(String toolId, ToolCategory category) {
        return ToolDefinitions.of(toolId, toolId, "test tool", category, RiskLevel.LOW, java.util.Map.of(),
                java.util.List.of(), java.util.Map.of());
    }
}
