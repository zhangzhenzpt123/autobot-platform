package com.example.grokbot.agent.orchestration;

import com.example.grokbot.agent.domain.AgentExecutionContext;
import com.example.grokbot.agent.domain.AgentRunResult;
import com.example.grokbot.agent.domain.AgentRuntimeEvent;
import com.example.grokbot.agent.runtime.impl.AgentRuntimeSupport;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

/**
 * Default orchestrator: routes {@code orchestrate=true} runs to the {@link BrainAgent} and every
 * other run to the {@link WorkerAgent} (single runtime execution).
 */
@Component
public class DefaultAgentOrchestrator implements AgentOrchestrator {

    private final BrainAgent brainAgent;
    private final WorkerAgent workerAgent;

    public DefaultAgentOrchestrator(BrainAgent brainAgent, WorkerAgent workerAgent) {
        this.brainAgent = brainAgent;
        this.workerAgent = workerAgent;
    }

    @Override
    public boolean shouldOrchestrate(AgentExecutionContext context) {
        return AgentRuntimeSupport.flag(context, "orchestrate");
    }

    @Override
    public Flux<AgentRuntimeEvent> stream(AgentExecutionContext context) {
        return shouldOrchestrate(context)
                ? brainAgent.orchestrate(context)
                : workerAgent.stream(context);
    }

    @Override
    public Mono<AgentRunResult> execute(AgentExecutionContext context) {
        return stream(context).collectList()
                .map(events -> AgentRuntimeSupport.toResult(framework(context), context, events));
    }

    private String framework(AgentExecutionContext context) {
        return shouldOrchestrate(context) ? "brain" : workerAgent.resolveFramework(context);
    }
}
