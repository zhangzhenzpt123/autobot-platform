package com.example.grokbot.agent.domain;

import java.util.Map;

/**
 * Everything a runtime adapter needs to execute one run. Runtime adapters must not leak their
 * framework types into the business modules: this record is the boundary.
 */
public record AgentExecutionContext(
        String userId,
        String botId,
        String taskId,
        String runId,
        String conversationId,
        String parentTaskId,
        String goal,
        AgentDefinition agent,
        Map<String, Object> metadata) {

    public AgentExecutionContext {
        metadata = metadata == null ? Map.of() : Map.copyOf(metadata);
    }

    public AgentExecutionContext withRunId(String newRunId) {
        return new AgentExecutionContext(userId, botId, taskId, newRunId, conversationId, parentTaskId,
                goal, agent, metadata);
    }

    public AgentExecutionContext withTaskId(String newTaskId) {
        return new AgentExecutionContext(userId, botId, newTaskId, runId, conversationId, parentTaskId,
                goal, agent, metadata);
    }
}
