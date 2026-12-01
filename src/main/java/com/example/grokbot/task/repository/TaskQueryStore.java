package com.example.grokbot.task.repository;

import com.example.grokbot.agent.domain.AgentTask;
import com.example.grokbot.task.domain.TaskQuery;
import reactor.core.publisher.Flux;

/**
 * Extended listing port of the task repository: filters, tenant scoping, sort by {@code createdAt}
 * descending and pagination are executed by the persistence adapter, not in memory by the service.
 */
public interface TaskQueryStore {

    Flux<AgentTask> query(TaskQuery query);
}
