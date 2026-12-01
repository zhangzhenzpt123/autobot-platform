package com.example.grokbot.agent.orchestration;

import com.example.grokbot.agent.domain.AgentExecutionContext;
import com.example.grokbot.agent.domain.AgentRunResult;
import com.example.grokbot.agent.domain.AgentRuntimeEvent;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

/**
 * Entry point of the intelligence layer: dispatches a run either to the brain (planning +
 * delegation) or to a worker (single runtime execution).
 */
public interface AgentOrchestrator {

    /** True when the execution context asks for planning/delegation. */
    boolean shouldOrchestrate(AgentExecutionContext context);

    /** Stream the run's platform events (terminal event is {@code Completed} or {@code Failed}). */
    Flux<AgentRuntimeEvent> stream(AgentExecutionContext context);

    /** Execute and return the terminal result. */
    Mono<AgentRunResult> execute(AgentExecutionContext context);
}
