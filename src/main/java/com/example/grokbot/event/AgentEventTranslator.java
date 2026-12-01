package com.example.grokbot.event;

import com.example.grokbot.agent.domain.AgentRuntimeEvent;
import com.example.grokbot.event.domain.PlatformEvent;
import java.util.Map;

/** Translates runtime events into platform events (framework agnostic). */
public interface AgentEventTranslator {

    PlatformEvent translate(AgentRuntimeEvent event, String userId, String botId, String taskId,
            String runId, String agentId, String parentAgentId);

    Map<String, Object> encode(Object value);
}
