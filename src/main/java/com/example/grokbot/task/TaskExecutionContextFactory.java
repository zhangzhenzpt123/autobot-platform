package com.example.grokbot.task;

import com.example.grokbot.agent.domain.AgentExecutionContext;
import com.example.grokbot.agent.domain.AgentTask;
import reactor.core.publisher.Mono;

/**
 * Builds the framework neutral {@link AgentExecutionContext} for one task attempt and injects the
 * resume information of the latest checkpoint. It is the seam where the agent module's
 * {@code AgentFactory} is applied without coupling the dispatcher to agent infrastructure.
 */
public interface TaskExecutionContextFactory {

    /**
     * @param task claimed task (attempts already incremented)
     * @param runId run created for this attempt
     * @param framework resolved framework id
     * @return execution context including checkpoint resume metadata when a checkpoint exists
     */
    Mono<AgentExecutionContext> create(AgentTask task, String runId, String framework);
}
