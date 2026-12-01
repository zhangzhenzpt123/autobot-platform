# Agent Runtime 适配说明

平台业务层只依赖 `com.example.grokbot.agent.runtime.AgentRuntime`：

```java
public interface AgentRuntime {
    String framework();
    Mono<AgentRunResult> execute(AgentExecutionContext context);
    Flux<AgentRuntimeEvent> stream(AgentExecutionContext context);
    Mono<Void> cancel(String runId);
    Mono<Void> resume(String runId, AgentResumeCommand command);
    default Mono<Boolean> healthy() { return Mono.just(true); }
}
```

`AgentRuntimeRegistry` 按 `framework` 解析适配器，默认值来自 `grokbot.agent.framework`。若配置的框架不可用且 `grokbot.agent.fallback-to-deterministic=true`，自动降级到 `deterministic`。

## 1. AgentScope Java 2.0.4

类：`com.example.grokbot.agent.runtime.agentscope.AgentScopeAgentRuntime`

| 环节 | 实现 |
| --- | --- |
| Agent 构造 | 每次 Run 新建 `io.agentscope.core.ReActAgent`（builder：name / sysPrompt / model / toolkit / maxIters） |
| 输入 | `UserMessage` + `RuntimeContext`（sessionId=runId，携带 taskId/agentId） |
| 流式 | `ReActAgent.streamEvents(input, runtimeContext)` → `Flux<AgentEvent>` |
| 事件翻译 | `AgentScopeEventTranslator`：TextBlockDelta→Thinking、ToolCallStart→ToolStarted、ToolResultEnd→ToolCompleted、RequireUserConfirm→ApprovalRequired、AgentResult/AgentEnd→Completed |
| 工具 | `PlatformAgentTool implements io.agentscope.core.tool.AgentTool` → 调用 `ToolInvoker`，工具调用必须过策略/审批 |
| 模型 | `AgentScopeModelFactory`：配置了 Key 时构造 `OpenAIChatModel`；否则 `DeterministicAgentScopeModel` |
| 取消 | `ReActAgent.interrupt()`（ActiveRun 映射 runId → agent） |
| 状态 | 不把 Agent 实例放在长期 Map；实例按 Run 创建、结束即 close。Task/Run/Checkpoint 才是持久状态 |

模型默认使用 **DeepSeek**：`grokbot.llm.provider=deepseek`、`base-url=https://api.deepseek.com`、`model=deepseek-chat`，API Key 默认读取环境变量 `DEEPSEEK_API_KEY`。配置了 Key 时两个框架都会构建真实的 OpenAI 兼容客户端；没有 Key 时自动使用确定性模型，ReAct 循环仍然执行，过程可重复、可断言。

## 2. Spring AI 2.0.2

类：`com.example.grokbot.agent.runtime.springai.SpringAiAgentRuntime`

| 环节 | 实现 |
| --- | --- |
| 客户端 | `ChatClient.builder(chatModel).build()` |
| 请求 | `prompt().system(...).user(...).toolCallbacks(...)` |
| 流式 | `stream().content()` → `Flux<String>` 翻译为 Thinking，末尾补 Completed |
| 工具 | `PlatformToolCallback implements org.springframework.ai.tool.ToolCallback` → `ToolInvoker`，发出 ToolStarted/ToolCompleted 事件 |
| 模型 | `SpringAiModelFactory`：`grokbot.llm.provider=spring-ai` 且配置 Key 时使用 `OpenAiChatModel`；否则 `DeterministicChatModel` |
| 取消 | ChatClient 无运行句柄，取消由 Task Runtime 释放订阅实现 |

真实模型初始化（`OpenAiChatOptions`）：

```yaml
grokbot:
  llm:
    provider: deepseek              # AgentScope 与 Spring AI 共用
    api-key: ${DEEPSEEK_API_KEY:}
    base-url: https://api.deepseek.com
    model: deepseek-chat
```

## 3. Deterministic Runtime

类：`com.example.grokbot.agent.runtime.impl.DeterministicAgentRuntime`

无外部依赖的纯平台实现：解析目标、可选调用允许的 `ToolInvoker` 工具、输出确定性 Markdown 结果。用于：

- 本地开发/演示（默认）
- CI 集成测试（不产生网络与费用）
- 框架不可用时的降级路径

## 4. 事件映射与业务消费

`AgentRuntimeEvent`（sealed interface）是框架与业务之间的唯一事件契约：

```java
sealed interface AgentRuntimeEvent {
    record Thinking(String content) ...
    record ToolStarted(String toolName, String toolCallId, Map<String,Object> arguments) ...
    record ToolCompleted(String toolName, String toolCallId, Object result, long durationMs) ...
    record Delegated(String childTaskId, String agentId, String goal) ...
    record ApprovalRequired(String approvalId, String toolName, String reason) ...
    record Completed(Object result) ...
    record Failed(String error) ...
}
```

`AgentEventTranslatorImpl` 把它翻译为 `PlatformEvent`（AGENT_THINKING / TOOL_STARTED / TOOL_COMPLETED / AGENT_DELEGATED / APPROVAL_REQUIRED / RUN_COMPLETED / TASK_FAILED），由 Task Runtime 持久化并通过 SSE 推送。

## 5. 如何新增一种 Agent 框架

1. 在 `agent/runtime/<new>` 实现 `AgentRuntime`：
   - `framework()` 返回稳定 id；
   - `stream(context)` 把框架原生事件映射到 `AgentRuntimeEvent`；
   - 工具调用统一交给 `ToolInvoker`（不要绕过策略/审批）；
   - 需要离线测试时提供确定性的 Model/ChatModel 适配。
2. 注册为 Spring `@Component`（`AgentRuntimeRegistry` 自动发现）。
3. 在任务提交时指定 `framework` 或修改 `grokbot.agent.framework`。
4. 补充事件翻译的单元测试与一条 E2E 任务测试。

边界：AgentScope/Spring AI 只负责“认知与工具调用编排”，不替代平台的 Task Runtime、持久化、Sandbox、Memory 和权限系统。