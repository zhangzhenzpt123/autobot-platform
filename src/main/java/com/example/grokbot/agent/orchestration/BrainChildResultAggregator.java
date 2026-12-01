package com.example.grokbot.agent.orchestration;

import com.example.grokbot.agent.domain.AgentTask;
import com.example.grokbot.task.ChildResultAggregator;
import java.util.List;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Mono;

/** Bridges the task runtime's parent resolution to the Brain agent's structured synthesis. */
@Component
public class BrainChildResultAggregator implements ChildResultAggregator {

    private final BrainAgent brainAgent;

    public BrainChildResultAggregator(BrainAgent brainAgent) {
        this.brainAgent = brainAgent;
    }

    @Override
    public Mono<String> aggregate(String parentTaskId, List<AgentTask> children) {
        return brainAgent.aggregateChildren(children);
    }
}
