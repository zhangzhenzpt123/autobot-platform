package com.example.grokbot.interfaces.http;

import com.example.grokbot.agent.runtime.AgentRuntimeRegistry;
import com.example.grokbot.common.util.Texts;
import com.example.grokbot.infrastructure.config.AutoBotProperties;
import com.example.grokbot.infrastructure.model.LlmSettingsService;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Mono;

/** System information: configured runtimes, persistence and capability flags. */
@RestController
@RequestMapping("/v1/system")
public class SystemController {

    private final AutoBotProperties properties;
    private final LlmSettingsService llmSettings;
    private final AgentRuntimeRegistry runtimeRegistry;
    private final ObjectProvider<com.example.grokbot.skill.SkillRegistry> skills;
    private final ObjectProvider<com.example.grokbot.tool.ToolRegistry> tools;

    public SystemController(AutoBotProperties properties, LlmSettingsService llmSettings,
            AgentRuntimeRegistry runtimeRegistry,
            ObjectProvider<com.example.grokbot.skill.SkillRegistry> skills,
            ObjectProvider<com.example.grokbot.tool.ToolRegistry> tools) {
        this.properties = properties;
        this.llmSettings = llmSettings;
        this.runtimeRegistry = runtimeRegistry;
        this.skills = skills;
        this.tools = tools;
    }

    @GetMapping("/info")
    public Mono<Map<String, Object>> info() {
        Map<String, Object> info = new LinkedHashMap<>();
        info.put("application", "autobot-platform");
        info.put("agentFramework", properties.getAgent().getFramework());
        info.put("agentFrameworks", runtimeRegistry.frameworks());
        info.put("persistence", properties.getPersistence().getMode());
        info.put("coordination", properties.getCoordination().getMode());
        info.put("authEnabled", !Texts.isBlank(properties.getSecurity().getApiToken()));
        info.put("trustsUserIdHeader", Texts.isBlank(properties.getSecurity().getApiToken()));
        info.put("llmProvider", llmSettings.current().provider());
        info.put("llmModel", llmSettings.current().model());
        info.put("llmReasoningEffort", llmSettings.current().reasoningEffort());
        info.put("llmActiveGateway", llmSettings.gateway() == null
                ? "deterministic" : llmSettings.gateway().provider());
        info.put("llmSource", llmSettings.current().source());
        info.put("maxConcurrentRuns", properties.getAgent().getMaxConcurrentRuns());
        info.put("queueEnabled", properties.getTask().isQueueEnabled());
        info.put("routineEnabled", properties.getRoutine().isEnabled());
        info.put("browserProvider", properties.getBrowser().getProvider());
        info.put("artifactStorage", properties.getArtifact().getStorage());
        var skillRegistry = skills.getIfAvailable();
        var toolRegistry = tools.getIfAvailable();
        return Mono.just(info)
                .flatMap(map -> skillRegistry == null ? Mono.just(map)
                        : skillRegistry.list().count().map(count -> {
                            map.put("skills", count);
                            return map;
                        }))
                .flatMap(map -> toolRegistry == null ? Mono.just(map)
                        : toolRegistry.list(new com.example.grokbot.tool.ToolRegistry.ToolQuery(null, null, null))
                                .count()
                                .map(count -> {
                                    map.put("tools", count);
                                    return map;
                                }));
    }
}