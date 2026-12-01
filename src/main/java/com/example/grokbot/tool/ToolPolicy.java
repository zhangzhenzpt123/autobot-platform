package com.example.grokbot.tool;

import com.example.grokbot.tool.domain.PolicyDecision;
import com.example.grokbot.tool.domain.ToolDefinition;
import com.example.grokbot.tool.domain.ToolInvocation;
import reactor.core.publisher.Mono;

/** Policy port implemented by the approval module (risk rules + Auto Review + scoped grants). */
public interface ToolPolicy {

    Mono<PolicyDecision> evaluate(ToolInvocation invocation, ToolDefinition definition);
}
