package com.example.grokbot.task;

import com.example.grokbot.agent.domain.AgentTask;
import java.util.List;
import reactor.core.publisher.Mono;

/**
 * Optional hook that turns finished child task summaries into a structured parent result. The task
 * runtime keeps the fallback concatenation, while the agent module can plug in Brain synthesis
 * (LLM when available, structured Markdown otherwise) without a module cycle.
 */
public interface ChildResultAggregator {

    Mono<String> aggregate(String parentTaskId, List<AgentTask> children);
}
