package com.example.grokbot.agent.runtime;

import com.example.grokbot.agent.domain.AgentExecutionContext;
import com.example.grokbot.agent.domain.AgentResumeCommand;
import com.example.grokbot.agent.domain.AgentRunResult;
import com.example.grokbot.agent.domain.AgentRuntimeEvent;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

/**
 * Framework neutral agent runtime port. AgentScope, Spring AI and future frameworks are only
 * infrastructure adapters behind this interface.
 */
public interface AgentRuntime {

    /** Stable framework id, for example {@code agentscope} or {@code spring-ai}. */
    String framework();

    /** Execute the task and return the terminal result. */
    Mono<AgentRunResult> execute(AgentExecutionContext context);

    /** Execute the task and stream fine grained events (the terminal event is {@code Completed} or {@code Failed}). */
    Flux<AgentRuntimeEvent> stream(AgentExecutionContext context);

    /** Best effort cancellation of a run. */
    Mono<Void> cancel(String runId);

    /** Resume a run suspended for approval or external execution. */
    Mono<Void> resume(String runId, AgentResumeCommand command);

    /** Lightweight readiness probe for the adapter (model configured, dependencies present, ...). */
    default Mono<Boolean> healthy() {
        return Mono.just(true);
    }
}
