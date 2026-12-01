package com.example.grokbot.agent.runtime.impl;

import com.example.grokbot.agent.runtime.AgentFrameworkNames;
import com.example.grokbot.agent.runtime.AgentRuntime;
import com.example.grokbot.agent.runtime.AgentRuntimeRegistry;
import com.example.grokbot.common.error.NotFoundException;
import com.example.grokbot.common.util.Texts;
import com.example.grokbot.infrastructure.config.AutoBotProperties;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import org.springframework.stereotype.Component;

/**
 * Discovers every {@link AgentRuntime} bean and resolves it by framework id.
 *
 * <p>The configured default framework is {@code grokbot.agent.framework}. When it is unavailable
 * and {@code grokbot.agent.fallback-to-deterministic} is enabled the registry transparently falls
 * back to the deterministic runtime so the platform always has a usable offline execution path.
 */
@Component
public class DefaultAgentRuntimeRegistry implements AgentRuntimeRegistry {

    private final Map<String, AgentRuntime> runtimes;
    private final AutoBotProperties properties;

    public DefaultAgentRuntimeRegistry(List<AgentRuntime> discovered, AutoBotProperties properties) {
        this.properties = properties;
        Map<String, AgentRuntime> byFramework = new LinkedHashMap<>();
        for (AgentRuntime runtime : discovered) {
            if (runtime == null || Texts.isBlank(runtime.framework())) {
                continue;
            }
            byFramework.put(normalize(runtime.framework()), runtime);
        }
        this.runtimes = Map.copyOf(byFramework);
    }

    @Override
    public AgentRuntime get(String framework) {
        return find(framework).orElseGet(() -> {
            String normalized = normalizeOrDefault(framework);
            if (!normalized.equals(AgentFrameworkNames.DETERMINISTIC)
                    && properties.getAgent().isFallbackToDeterministic()) {
                AgentRuntime fallback = runtimes.get(AgentFrameworkNames.DETERMINISTIC);
                if (fallback != null) {
                    return fallback;
                }
            }
            throw new NotFoundException("agent-runtime", normalized);
        });
    }

    @Override
    public Optional<AgentRuntime> find(String framework) {
        return Optional.ofNullable(runtimes.get(normalizeOrDefault(framework)));
    }

    @Override
    public AgentRuntime defaultRuntime() {
        String configured = normalizeOrDefault(properties.getAgent().getFramework());
        AgentRuntime runtime = runtimes.get(configured);
        if (runtime != null) {
            return runtime;
        }
        if (properties.getAgent().isFallbackToDeterministic()) {
            AgentRuntime fallback = runtimes.get(AgentFrameworkNames.DETERMINISTIC);
            if (fallback != null) {
                return fallback;
            }
        }
        throw new NotFoundException("agent-runtime", configured);
    }

    @Override
    public List<String> frameworks() {
        return List.copyOf(new ArrayList<>(runtimes.keySet()));
    }

    private String normalizeOrDefault(String framework) {
        if (Texts.isBlank(framework)) {
            return normalizeOrDefault(properties.getAgent().getFramework());
        }
        return normalize(framework);
    }

    private static String normalize(String framework) {
        return framework.trim().toLowerCase(Locale.ROOT).replace('_', '-');
    }
}
