package com.example.grokbot.agent.runtime.impl;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.example.grokbot.agent.domain.AgentExecutionContext;
import com.example.grokbot.agent.domain.AgentResumeCommand;
import com.example.grokbot.agent.domain.AgentRunResult;
import com.example.grokbot.agent.domain.AgentRuntimeEvent;
import com.example.grokbot.agent.runtime.AgentFrameworkNames;
import com.example.grokbot.agent.runtime.AgentRuntime;
import com.example.grokbot.agent.support.TestFixtures;
import com.example.grokbot.common.error.NotFoundException;
import com.example.grokbot.infrastructure.config.AutoBotProperties;
import java.util.List;
import org.junit.jupiter.api.Test;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

class DefaultAgentRuntimeRegistryTest {

    @Test
    void resolvesByFrameworkIdAndListsThem() {
        AgentRuntime deterministic = runtime(AgentFrameworkNames.DETERMINISTIC);
        AgentRuntime springAi = runtime(AgentFrameworkNames.SPRING_AI);
        AutoBotProperties properties = TestFixtures.properties();
        properties.getAgent().setFramework(AgentFrameworkNames.SPRING_AI);
        DefaultAgentRuntimeRegistry registry = new DefaultAgentRuntimeRegistry(
                List.of(deterministic, springAi), properties);

        assertSame(springAi, registry.get("spring-ai"));
        assertSame(springAi, registry.get("SPRING_AI"));
        assertSame(deterministic, registry.get("deterministic"));
        assertTrue(registry.find("missing").isEmpty());
        assertEquals(List.of(AgentFrameworkNames.DETERMINISTIC, AgentFrameworkNames.SPRING_AI),
                registry.frameworks().stream().sorted().toList());
    }

    @Test
    void defaultRuntimeUsesConfiguredFramework() {
        AutoBotProperties properties = TestFixtures.properties();
        properties.getAgent().setFramework("spring-ai");
        AgentRuntime deterministic = runtime(AgentFrameworkNames.DETERMINISTIC);
        AgentRuntime springAi = runtime(AgentFrameworkNames.SPRING_AI);
        DefaultAgentRuntimeRegistry registry = new DefaultAgentRuntimeRegistry(
                List.of(deterministic, springAi), properties);

        assertSame(springAi, registry.defaultRuntime());
    }

    @Test
    void fallsBackToDeterministicWhenConfiguredFrameworkIsUnavailable() {
        AutoBotProperties properties = TestFixtures.properties();
        properties.getAgent().setFramework("agentscope");
        properties.getAgent().setFallbackToDeterministic(true);
        AgentRuntime deterministic = runtime(AgentFrameworkNames.DETERMINISTIC);
        DefaultAgentRuntimeRegistry registry = new DefaultAgentRuntimeRegistry(
                List.of(deterministic), properties);

        assertSame(deterministic, registry.defaultRuntime());
        assertSame(deterministic, registry.get(AgentFrameworkNames.AGENTSCOPE));
    }

    @Test
    void throwsWhenFallbackIsDisabled() {
        AutoBotProperties properties = TestFixtures.properties();
        properties.getAgent().setFramework("agentscope");
        properties.getAgent().setFallbackToDeterministic(false);
        AgentRuntime deterministic = runtime(AgentFrameworkNames.DETERMINISTIC);
        DefaultAgentRuntimeRegistry registry = new DefaultAgentRuntimeRegistry(
                List.of(deterministic), properties);

        assertThrows(NotFoundException.class, registry::defaultRuntime);
        assertThrows(NotFoundException.class,
                () -> registry.get(AgentFrameworkNames.AGENTSCOPE));
    }

    @Test
    void blankFrameworkResolvesToDefault() {
        AutoBotProperties properties = TestFixtures.properties();
        AgentRuntime deterministic = runtime(AgentFrameworkNames.DETERMINISTIC);
        DefaultAgentRuntimeRegistry registry = new DefaultAgentRuntimeRegistry(
                List.of(deterministic), properties);

        assertSame(deterministic, registry.get(null));
        assertSame(deterministic, registry.get("  "));
    }

    private static AgentRuntime runtime(String framework) {
        return new AgentRuntime() {
            @Override
            public String framework() {
                return framework;
            }

            @Override
            public Mono<AgentRunResult> execute(AgentExecutionContext context) {
                return Mono.empty();
            }

            @Override
            public Flux<AgentRuntimeEvent> stream(AgentExecutionContext context) {
                return Flux.empty();
            }

            @Override
            public Mono<Void> cancel(String runId) {
                return Mono.empty();
            }

            @Override
            public Mono<Void> resume(String runId, AgentResumeCommand command) {
                return Mono.empty();
            }
        };
    }
}
