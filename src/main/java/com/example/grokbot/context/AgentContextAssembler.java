package com.example.grokbot.context;

import com.example.grokbot.agent.domain.AgentExecutionContext;
import com.example.grokbot.agent.domain.AgentTask;
import reactor.core.publisher.Mono;

/**
 * Single entry point that turns a task into the prompt context block. Every runtime (AgentScope,
 * Spring AI, deterministic) consumes the same block, so conversation history, rolling summary,
 * long term memory, deliverables and attachments cannot silently fall out of the main chain.
 */
public interface AgentContextAssembler {

    Mono<AssembledContext> assemble(AgentTask task, AgentExecutionContext base);
}
