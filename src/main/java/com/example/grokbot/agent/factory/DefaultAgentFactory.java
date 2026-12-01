package com.example.grokbot.agent.factory;

import com.example.grokbot.agent.domain.AgentDefinition;
import com.example.grokbot.agent.domain.AgentTask;
import com.example.grokbot.agent.repository.AgentDefinitionRepository;
import com.example.grokbot.bot.domain.BotProfile;
import com.example.grokbot.bot.repository.BotRepository;
import com.example.grokbot.common.enums.BotStatus;
import com.example.grokbot.common.util.Texts;
import com.example.grokbot.infrastructure.config.AutoBotProperties;
import com.example.grokbot.skill.SkillRegistry;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Mono;

/**
 * Default {@link AgentFactory}: turns durable bot profiles into materialised
 * {@link AgentDefinition}s (identity + rendered skill instructions + tool ids + framework) and
 * derives ephemeral worker definitions for delegated subtasks.
 *
 * <p>The rendered system prompt is deterministic so task execution and tests are reproducible; it
 * never leaks credentials and never trusts ids supplied by a prompt.
 */
@Component
public class DefaultAgentFactory implements AgentFactory {

    private static final Logger log = LoggerFactory.getLogger(DefaultAgentFactory.class);

    private final ObjectProvider<BotRepository> botRepository;
    private final ObjectProvider<SkillRegistry> skillRegistry;
    private final ObjectProvider<AgentDefinitionRepository> definitions;
    private final AutoBotProperties properties;

    public DefaultAgentFactory(ObjectProvider<BotRepository> botRepository,
            ObjectProvider<SkillRegistry> skillRegistry,
            ObjectProvider<AgentDefinitionRepository> definitions, AutoBotProperties properties) {
        this.botRepository = botRepository;
        this.skillRegistry = skillRegistry;
        this.definitions = definitions;
        this.properties = properties;
    }

    @Override
    public Mono<AgentDefinition> forBot(String userId, String botId) {
        BotRepository repository = botRepository.getIfAvailable();
        Mono<BotProfile> bot = repository == null ? Mono.empty()
                : repository.findById(userId, botId);
        return bot
                .switchIfEmpty(Mono.fromSupplier(() -> syntheticBot(userId, botId)))
                .flatMap(this::materialize);
    }

    @Override
    public Mono<AgentDefinition> forTask(AgentTask task) {
        return forBot(task.userId(), task.botId()).map(definition -> {
            Map<String, Object> config = new LinkedHashMap<>(definition.config());
            config.put("taskId", task.taskId());
            putIfPresent(config, "parentTaskId", task.parentTaskId());
            if (task.priority() != null) {
                config.put("priority", task.priority().name());
            }
            if (!Texts.isBlank(task.framework())) {
                config.put("framework", task.framework());
            }
            Object role = task.context().get("role");
            String effectiveRole = role == null ? definition.role() : String.valueOf(role);
            return new AgentDefinition(definition.agentId(), definition.userId(),
                    definition.botId(), definition.name(), effectiveRole,
                    definition.systemPrompt(), definition.skillIds(), definition.toolIds(),
                    definition.modelId(), config, definition.createdAt(), Instant.now());
        });
    }

    @Override
    public Mono<AgentDefinition> createWorker(AgentDefinition parent, String role, String goal) {
        String workerRole = Texts.isBlank(role) ? "worker" : role.strip();
        String workerName = "worker-" + slug(workerRole);
        Map<String, Object> config = new LinkedHashMap<>(parent.config());
        config.put("worker", true);
        config.put("role", workerRole);
        config.put("goal", goal == null ? "" : goal);
        config.put("parentAgentId", parent.agentId());
        config.put("orchestrate", false);
        String systemPrompt = parent.systemPrompt() + "\n\n## Worker role\n"
                + "You are the delegated worker `" + workerRole + "`. Execute only the assigned\n"
                + "subtask, stay inside the parent bot's tools and skills, and return a concise\n"
                + "Markdown result.\n\n## Assigned subtask\n"
                + (Texts.isBlank(goal) ? "(none)" : goal.strip()) + "\n";
        AgentDefinition worker = new AgentDefinition(
                parent.agentId() + ":worker:" + slug(workerRole),
                parent.userId(), parent.botId(), workerName, workerRole, systemPrompt,
                parent.skillIds(), parent.toolIds(), parent.modelId(), config, Instant.now(),
                Instant.now());
        AgentDefinitionRepository repository = definitions.getIfAvailable();
        if (repository == null) {
            return Mono.just(worker);
        }
        return repository.save(worker).onErrorResume(error -> {
            log.debug("Unable to persist worker definition {}: {}", worker.agentId(),
                    error.toString());
            return Mono.just(worker);
        });
    }

    @Override
    public String resolveFramework(BotProfile bot) {
        if (bot != null) {
            Object fromConfig = bot.config().get("framework");
            if (fromConfig instanceof String value && !value.isBlank()) {
                return value.trim().toLowerCase(Locale.ROOT);
            }
        }
        return properties.getAgent().getFramework();
    }

    /** Default agent definition for users of a bot that does not exist (offline/e2e safety net). */
    public Mono<AgentDefinition> defaultAgent(String userId, String botId) {
        return forBot(userId, botId);
    }

    private Mono<AgentDefinition> materialize(BotProfile bot) {
        return renderSkillInstructions(bot.skillIds()).flatMap(instructions -> {
            AgentDefinition definition = buildDefinition(bot, instructions);
            AgentDefinitionRepository repository = definitions.getIfAvailable();
            if (repository == null) {
                return Mono.just(definition);
            }
            return repository.save(definition)
                    .onErrorResume(error -> {
                        log.debug("Unable to persist agent definition {}: {}",
                                definition.agentId(), error.toString());
                        return Mono.just(definition);
                    });
        });
    }

    private Mono<List<String>> renderSkillInstructions(List<String> skillIds) {
        SkillRegistry registry = skillRegistry.getIfAvailable();
        if (registry == null || skillIds == null || skillIds.isEmpty()) {
            return Mono.just(List.of());
        }
        return registry.renderInstructions(skillIds)
                .onErrorResume(error -> {
                    log.warn("Unable to render skill instructions: {}", error.toString());
                    return Mono.just(List.of());
                })
                .defaultIfEmpty(List.of());
    }

    private AgentDefinition buildDefinition(BotProfile bot, List<String> skillInstructions) {
        String agentId = "agent_" + slug(bot.botId());
        List<String> instructions = new ArrayList<>();
        if (skillInstructions != null) {
            instructions.addAll(skillInstructions);
        }
        Map<String, Object> config = new LinkedHashMap<>(bot.config());
        config.put("framework", resolveFramework(bot));
        config.put("botStatus", bot.status() == null ? BotStatus.ACTIVE.name() : bot.status().name());
        return new AgentDefinition(agentId, bot.userId(), bot.botId(), bot.name(), bot.role(),
                composeSystemPrompt(bot, instructions), bot.skillIds(), bot.toolIds(),
                bot.modelId(), config, bot.createdAt() == null ? Instant.now() : bot.createdAt(),
                Instant.now());
    }

    private String composeSystemPrompt(BotProfile bot, List<String> skillInstructions) {
        StringBuilder prompt = new StringBuilder();
        String name = Texts.isBlank(bot.name()) ? "Assistant" : bot.name();
        String role = Texts.isBlank(bot.role()) ? "general assistant" : bot.role();
        prompt.append("# Identity\n");
        prompt.append("You are ").append(name).append(", a persistent agent with the role of ")
                .append(role).append(".\n");
        if (!Texts.isBlank(bot.description())) {
            prompt.append(bot.description().strip()).append("\n");
        }
        if (!Texts.isBlank(bot.systemPrompt())) {
            prompt.append("\n# Bot instructions\n").append(bot.systemPrompt().strip())
                    .append("\n");
        }
        if (!skillInstructions.isEmpty()) {
            prompt.append("\n# Skills\n");
            for (String instruction : skillInstructions) {
                if (!Texts.isBlank(instruction)) {
                    prompt.append(instruction.strip()).append("\n\n");
                }
            }
        }
        if (!bot.toolIds().isEmpty()) {
            prompt.append("\n# Tools\nAllowed tool ids: ")
                    .append(String.join(", ", bot.toolIds())).append(".\n")
                    .append("Call tools only through the platform tool runtime; never claim a\n")
                    .append("tool executed unless it returned a result.\n");
        }
        prompt.append("\n# Operating rules\n")
                .append("- Respect the tenant, bot and task scope given in the execution context.\n")
                .append("- Use memory context when it is provided, never invent user facts.\n")
                .append("- Answer in concise Markdown, summarise actions and their results.\n");
        return prompt.toString();
    }

    private BotProfile syntheticBot(String userId, String botId) {
        Instant now = Instant.now();
        return new BotProfile(botId, userId, botId, "general assistant",
                "Synthetic bot profile used when the durable profile is not available.", "",
                properties.getLlm().getModel(), BotStatus.ACTIVE, List.of(), List.of(), Map.of(),
                now, now);
    }

    private static void putIfPresent(Map<String, Object> config, String key, String value) {
        if (!Texts.isBlank(value)) {
            config.put(key, value);
        }
    }

    private static String slug(String value) {
        return Texts.slug(Texts.isBlank(value) ? "agent" : value);
    }
}
