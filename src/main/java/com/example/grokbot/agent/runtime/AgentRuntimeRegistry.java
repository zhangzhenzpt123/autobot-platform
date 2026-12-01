package com.example.grokbot.agent.runtime;

import java.util.List;
import java.util.Optional;

/** Resolves a runtime adapter by framework id. */
public interface AgentRuntimeRegistry {

    AgentRuntime get(String framework);

    Optional<AgentRuntime> find(String framework);

    AgentRuntime defaultRuntime();

    List<String> frameworks();
}
