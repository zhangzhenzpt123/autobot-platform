package com.example.grokbot.agent.domain;

/** Message types of the agent collaboration protocol. */
public enum AgentMessageType {
    TASK_DELEGATION,
    TASK_RESULT,
    TASK_STATUS,
    INFORM,
    QUERY,
    APPROVAL_REQUEST
}
