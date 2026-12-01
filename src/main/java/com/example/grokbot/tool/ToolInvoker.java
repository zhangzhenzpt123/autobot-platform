package com.example.grokbot.tool;

import com.example.grokbot.tool.domain.ToolExecutionResult;
import com.example.grokbot.tool.domain.ToolInvocation;
import reactor.core.publisher.Mono;

/**
 * Single entry point for tool execution: tenant scoping, idempotency, policy evaluation,
 * approval gate, execution and event emission.
 */
public interface ToolInvoker {

    Mono<ToolExecutionResult> invoke(ToolInvocation invocation);

    /** Resolve an approval and continue the suspended invocation. */
    Mono<ToolExecutionResult> resume(String approvalId, com.example.grokbot.common.enums.ApprovalDecision decision);
}
