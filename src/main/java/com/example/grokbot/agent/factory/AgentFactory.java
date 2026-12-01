package com.example.grokbot.agent.factory;

import com.example.grokbot.agent.domain.AgentDefinition;
import com.example.grokbot.agent.domain.AgentTask;
import com.example.grokbot.bot.domain.BotProfile;
import reactor.core.publisher.Mono;

/**
 * Materialises durable agent definitions from bot profiles / tasks and creates ephemeral worker
 * agents for delegated work. Implemented by the agent runtime module.
 */
public interface AgentFactory {

    /** Build (or rebuild) the agent definition for a bot, injecting skills, tools and memory. */
    Mono<AgentDefinition> forBot(String userId, String botId);

    /** Build the agent definition used to execute a task (may specialise the bot agent). */
    Mono<AgentDefinition> forTask(AgentTask task);

    /** Create an ephemeral worker definition for a delegated subtask. */
    Mono<AgentDefinition> createWorker(AgentDefinition parent, String role, String goal);

    /** Resolve which framework should execute a bot (bot config > global config). */
    String resolveFramework(BotProfile bot);
}
