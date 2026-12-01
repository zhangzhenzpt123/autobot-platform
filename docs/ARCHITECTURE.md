# AutoBot 复刻平台 · 架构实现说明

本文档说明 `autobot-platform` 如何把 [README](../README.md) 中的需求文档落地为可编译、可运行、可测试的 Java 21 + Spring Boot 4 + WebFlux 工程。

## 1. 技术栈与版本

| 组件 | 版本 | 说明 |
| --- | --- | --- |
| Java | 21 | 使用 records / sealed interface / virtual-thread-ready 代码 |
| Spring Boot | 4.0.8 | WebFlux、Reactive MongoDB、Reactive Redis、Actuator。需求文档初始建议 3.5.x，但 Spring AI 2.0.2 与 AgentScope 2.0.4 的 Spring Boot 基线为 4.0.x，故升级到 4.0.8 |
| AgentScope Java | **2.0.4** | `io.agentscope:agentscope-core`，真实 `ReActAgent` 集成 |
| Spring AI | **2.0.2** | `org.springframework.ai:spring-ai-client-chat`，真实 `ChatClient` 集成 |
| MongoDB | Reactive Driver | 生产持久化适配器（`grokbot.persistence.mode=mongo`） |
| Redisson | 3.52.0 | 分布式锁、多 Pod 调度协调 |
| Redis | Reactive + Pub/Sub | 事件总线、队列（可选） |
| Playwright | 1.64.0（可选） | 浏览器自动化 Provider |
| AWS SDK S3 | 2.58.0（可选） | KS3 / S3 兼容对象存储 |

默认配置为 **离线可运行**：`persistence=memory`、`coordination=memory`；模型默认 **DeepSeek**（`provider=deepseek`、`model=deepseek-chat`、`base-url=https://api.deepseek.com`，API Key 从环境变量 `DEEPSEEK_API_KEY` 读取）。未配置 Key 时自动降级为确定性模型，因此不依赖任何外部服务或 API Key 也能完整演示和跑 CI。切换到 Mongo / Redis 只需要改配置（见 [OPERATIONS.md](OPERATIONS.md)）。

## 2. 模块边界

单 Maven 模块、Package 模块化。`agent`、`task`、`memory`、`sandbox` 等业务模块之间 **不直接访问对方 Repository**，只通过 Application Interface、Domain Event 和 `DocumentStore` 端口协作。

```
com.example.grokbot
├── AutoBotApplication
├── common/            # 枚举、错误、租户上下文、文档集合名、工具类
├── bot/               # Bot 身份聚合（持久化身份，不随 Chat 生命周期销毁）
├── chat/              # Chat / Conversation / Message
├── agent/
│   ├── domain/        # AgentDefinition / AgentTask / AgentRun / Checkpoint / 协作消息 / Runtime 事件
│   ├── runtime/       # AgentRuntime 端口 + AgentScope / Spring AI / Deterministic 适配器
│   ├── factory/       # 从 Bot 物化 AgentDefinition
│   ├── orchestrator/  # Brain（规划/委派）+ Worker（执行）
│   └── collaboration/ # Agent 间消息协议与持久化
├── task/              # Task Runtime：队列、CAS 抢占、租约、重试、检查点恢复
├── memory/            # L1~L4 记忆、召回、异步提取、Embedding、向量索引
├── skill/             # Markdown + YAML 技能加载/注册/渲染
├── tool/              # Tool Registry / Invoker / 内置工具 / MCP
├── sandbox/           # SandboxRuntime 端口 + Local Provider + Browser Provider
├── routine/           # CRON / INTERVAL / WEBHOOK / EVENT 触发与持久化调度
├── approval/          # Policy Engine + Auto Review + HITL + 作用域授权
├── artifact/          # Artifact 元数据 + 对象存储（本地/KS3-S3）
├── deliverable/       # 10 种交付物生成器 + 内置交付物 Bot（HTML/Markdown/思维导图/系统架构图/draw.io/Excalidraw/Mermaid/Open Design/SVG/PPTX）
├── event/             # 平台事件模型、持久化事件仓库、Live Bus、事件翻译、SSE
├── infrastructure/    # 配置、DocumentStore（内存/Mongo）、协调、模型网关、可观测性
└── interfaces/http/   # REST + SSE 控制器、DTO、全局异常、租户过滤器
```

依赖方向：`interfaces → application services → domain/ports`；`infrastructure` 实现端口；业务模块不 import 框架适配器。

## 3. 领域模型与状态机

### 3.1 Bot / Chat / Task / Run 分离

- **Bot**（`BotProfile`）：长期身份，拥有记忆、工具、技能、Routine、Chat 和 Artifact。
- **Chat**（`Conversation` / `ChatMessage`）：交互界面，不拥有记忆；支持 DIRECT 与 GROUP（多 Bot 协作）。
- **Task**（`AgentTask`）：一次或多次执行的目标与状态，可重试、可恢复、可被委派（`parentTaskId`）。
- **Run**（`AgentRun`）：单次执行尝试，记录 framework、attempt、usage、checkpoint。

`TaskStatus` 与 `RunStatus` 完全分离，状态迁移通过 `TaskStatus.canTransitionTo` 显式约束：

```
Task: RUNNING
  ├── Run 1: COMPLETED（失败后重试）
  ├── Run 2: COMPLETED
  └── Run 3: WAITING_APPROVAL
```

### 3.2 任务执行链路

```
POST /v1/bots/{botId}/tasks
        │
        ▼
TaskService.submit ──► agent_tasks (QUEUED) ──► PlatformEvent TASK_QUEUED
        │
        ▼
TaskQueue ──► TaskQueueWorker ──► TaskDispatchService.dispatch
        │
        ├── CAS claim (markRunning: status ∈ {CREATED,QUEUED,RETRYING} → RUNNING)
        ├── AgentRun (RUNNING) + lease + heartbeat
        ├── AgentFactory.forTask → AgentDefinition（注入 Skill/Tool/Memory 上下文）
        ├── AgentRuntimeRegistry.get(task.framework).stream(context)
        │       ├── AgentScopeAgentRuntime（ReActAgent.streamEvents）
        │       ├── SpringAiAgentRuntime（ChatClient.stream）
        │       └── DeterministicAgentRuntime（离线默认）
        ├── AgentEventTranslator → PlatformEvent
        ├── PlatformEventService.publish（持久化 + 实时总线 + Spring Event）
        ├── Checkpoint 持久化（每个工具步骤后）
        └── 终态：TASK_COMPLETED / TASK_FAILED / TASK_CANCELLED
```

关键约束：

- `markRunning` 必须是条件更新（CAS），只有成功更新一个文档的 Worker 获得执行权。
- 一个任务最多 `grokbot.task.max-attempts` 次尝试，指数退避写入 `RETRYING` 后重新入队。
- 恢复时从最后一个 Checkpoint 继续，而不是重放整个 Prompt；外部副作用使用 `idempotencyKey` 去重。
- 取消会传播到 `AgentRuntime.cancel(runId)` 并释放租约。

## 4. Agent 层：同时适配 AgentScope 2.0.4 与 Spring AI 2.0.2

统一端口：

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

三个实现（`agent/runtime/`）：

| 实现 | 框架 | 关键类 | 说明 |
| --- | --- | --- | --- |
| `AgentScopeAgentRuntime` | AgentScope Java 2.0.4 | `io.agentscope.core.ReActAgent`、`Toolkit`、`RuntimeContext` | 每次 Run 新建 ReActAgent（Agent 实例可丢弃，状态在 Task/Run）；原生事件翻译为平台事件；工具通过 `PlatformAgentTool` 统一走 `ToolInvoker` |
| `SpringAiAgentRuntime` | Spring AI 2.0.2 | `ChatClient`、`ToolCallback`、`ChatModel` | 流式 `stream().content()`；工具以 `ToolCallback` 桥接 `ToolInvoker`；`ChatModel` 缺失时降级 |
| `DeterministicAgentRuntime` | 无 | 纯平台实现 | 离线/测试默认，行为确定、可重复 |

**为什么两个适配器都能离线跑？**

- AgentScope 适配器注入 `io.agentscope.core.model.Model`；未配置 API Key 时使用 `DeterministicAgentScopeModel`，ReAct 循环仍然真实执行，只是模型输出是确定性的。
- Spring AI 适配器在无 `ChatModel` Bean 时使用内置确定性模型；配置 `grokbot.llm.provider=spring-ai` + API Key 后自动切换为 `OpenAiChatModel`（OpenAI 兼容端点）。
- 平台内部服务（Brain 规划、记忆提取、Auto Review）使用 `LlmGateway`；默认 `DeterministicLlmGateway`，可用 `SpringAiLlmGateway` 切换。

事件翻译（统一为 `AgentRuntimeEvent`）：

| 框架原生事件 | 平台事件 | UI 语义 |
| --- | --- | --- |
| TextBlockDelta / stream chunk | `Thinking` | 打字机输出 |
| ToolCallStart | `ToolStarted` | 工具开始 |
| ToolResultEnd / ToolCallback return | `ToolCompleted` | 工具完成 |
| 子任务创建 | `Delegated` | Agent 委派 |
| RequireUserConfirm / 策略挂起 | `ApprovalRequired` | 等待人工审批 |
| AgentResult / 最终响应 | `Completed` | 终态 |
| 任意异常 | `Failed` | 失败 |

Brain + Worker：

- `BrainAgent` 使用 `LlmGateway` 把目标拆成 `OrchestrationPlan`（JSON），通过 `TaskService.submit(parentTaskId=...)` 创建子任务，等待 `WAITING_CHILDREN` 汇总；父任务完成时由 `ChildResultAggregator` 桥接 Brain 的结构化/LLM 汇总（离线回退保留每个子任务的 role/status/goal/result，而不是简单拼接摘要）。
- `WorkerAgent` 用 `AgentRuntime` 执行单个子目标，可注入 Skill 指令、记忆上下文、允许工具集。
- Agent 之间只通过 `AgentMessage`（持久化到 `agent_messages`）通信，不共享内存对象。

## 5. 记忆系统（四层 + 异步提取）

| 层 | 存储 | 实现 |
| --- | --- | --- |
| L1 Working | 内存 / `DocumentStore`（mongo 模式自动持久化） | `WorkingMemoryStore`：每轮 user/assistant/任务结果写入，按 conversation 召回；后台 TTL 清理 |
| L2 Episodic | `bot_memories` | 任务完成后 `MemoryExtractionService` 异步写入 |
| L3 Semantic | `bot_memories` + 向量索引 | `memory_vectors` / 内存余弦 / Milvus REST |
| L4 Artifact | 对象存储 + `artifacts` | `ArtifactService` |

召回流程：`MemoryQuery`（带 conversationId，L1 走 working store，L2/L3/L4 跨会话）→ 向量相似度 + 最近候选关键词扫描 → `importance × confidence / similarity / recency / accessCount / pinned` 排序 → MMR 多样性 + 近似去重 → 按 token 预算逐条头尾压缩 → `MemoryContextRenderer` 输出带 `pinned/source/confidence/age/memoryId` 的 Prompt 片段。**不会把所有记忆直接塞进 Prompt。**

生命周期：

- 写入时统一补齐 `confidence / validFrom / validUntil / lastConfirmedAt / pinned / contentHash`（metadata 内，保持记录 schema 兼容）。
- 同内容重复写入按 `(userId, botId, layer, conversationId, contentHash)` 合并：复用 memoryId，importance/confidence 取最大，刷新 `lastConfirmedAt`，避免重复条目污染召回；非 L1/非 L4 层再按关键词相似度做一次模糊合并（`grokbot.memory.merge.*`），并把被替换的旧表述保存在 `previousContent` 便于审计。
- 召回时过滤 `validUntil` 已过期、`validFrom` 未生效的记忆；`pinned=true` 的记忆不受 importance 阈值限制。
- 管理 API：列表、单条详情、单条删除（同时删向量和 L1）、固定/取消固定（`/v1/memories/...`）；控制台「记忆」页直接调用这些接口。
- 重要交付物在 `ArtifactService` 创建/升版时登记为 L4 记忆（只存名称、artifactId、version、mime），跨会话可通过记忆召回发现，正文仍按 artifactId 读取。

写入绝不在 SSE 主链路同步执行：任务完成事件 `MEMORY_EXTRACT_REQUESTED` → Spring Event → `MemoryExtractionWorker`（boundedElastic）→ LLM 结构化提取 → 去重/校验 → 持久化 + 向量化。崩溃遗留的 PROCESSING job 会被 `findStaleProcessing` 自动 requeue；空任务/纯「已完成」结果会被跳过，避免污染记忆。

### 5.1 上下文工程（统一装配 + token 预算）

所有任务（聊天、API、Routine、子任务）在 `DefaultTaskExecutionContextFactory` 中经过同一个 `AgentContextAssembler`，分区与预算由 `grokbot.context.*` 控制：

```
[Stable prefix]  系统提示 + 会话滚动摘要 + 固定约束（不压缩）
[Recent turns]   摘要之后最近 N 条消息原文（每条头尾截断）
[Artifacts]      本会话交付物：结构大纲 + 头尾摘录 + artifactId/version
[Attachments]    本轮 + 此前轮次附件：摘要 + 头尾摘录 + attachmentId
[Memory]         L1 工作记忆 + L2/L3 长期记忆（带来源/置信度/年龄）
[Sources]        本次请求的实时搜索来源
[Current]        当前用户请求（永不压缩，沿用 goal）
```

- 使用 `Texts.estimateTokens`（CJK 1 字≈1 token，拉丁 4 字符≈1 token）按分区预算，超预算时按来源→记忆→附件→交付物→最近对话的顺序压缩，摘要和固定约束永不丢弃。
- `ConversationSummaryService` 每 N 条消息异步滚动摘要（LLM 可用时模型生成，否则确定性回退），保存于 `conversation_summaries` 集合；原始消息不删除，可回溯。
- 任务上下文只保存引用（`previousArtifactIds`、`attachmentIds`、`conversationAttachmentIds`、`messageId`），不再把 12k 字符产物正文塞进任务文档。
- 装配结果写入 `contextBlock`，`contextMetrics`（contextTokens/分区 token/召回命中/附件数等）写入任务元数据并落到 `AgentRun.usage`；`GET /v1/tasks/{taskId}/context` 可只读预览下一次运行将收到的完整上下文与指标，便于调试和评测。

## 6. Skill 与 Tool

Skill：Markdown + YAML front matter，字段包括 `name/description/version/required_tools/input_schema/output_schema/safety_policy`。**Teach by Demonstration** 通过 `POST /v1/skills/drafts` 把录制的操作步骤转换为禁用状态的技能草稿（含决策规则、审批边界、复核清单），人工验证后再启用。`MarkdownSkillParser` 解析，`SkillLoader` 扫描 `grokbot.skills.locations`（classpath 与 file），`SkillRegistry` 提供热重载，`PromptSkillExecutor` 负责输入校验与指令渲染。

Tool：`ToolRegistry`（工具元数据）+ `ToolExecutor`（单工具实现）+ `ToolInvoker`（统一入口：租户校验 → 幂等 → 策略 → 审批 → 执行 → 事件）。内置工具：

`shell.exec`、`fs.read`、`fs.write`、`fs.list`、`http.fetch`、`memory.search`、`memory.remember`、`task.delegate`、`task.status`、`browser.navigate`、`browser.extract`、`artifact.create`、`skill.run`。

所有 Agent 工具调用必须经过 `ToolInvoker`，模型不能绕过策略直接执行。超长工具结果由 `ToolResultCompressor` 按类型压缩：网页类去掉 script/style/标签，shell 类保留头尾与 error/exception 关键行，其他类型统一头尾压缩，避免单个工具结果挤占上下文预算。

## 7. Routine 引擎

```
RoutineDefinition（CRON / INTERVAL / WEBHOOK / EVENT）
   → TriggerEngine（Spring CronExpression / ISO-8601 Duration / 事件匹配）
   → PersistentRoutineScheduler（数据库持久化 nextTriggerAt）
   → DistributedLock（多 Pod 防重复）
   → RoutineRunner → TaskService.submit → AgentRuntime
   → RoutineRun（执行记录）+ PlatformEvent
```

- 定义与执行记录持久化（`routines` / `routine_runs`），JVM 重启不丢失。
- Webhook 使用 `triggerExpression` / `grokbot.routine.webhook-secret` 校验 token，幂等键避免重复执行。
- `markTriggered` 条件更新保证多 Pod 只有一个实例触发同一时间片。

## 8. 安全与审批

```
Tool Call → ToolInvoker → PolicyEngine → AutoReview
                ├── DENY → 拒绝（审计）
                ├── ALLOW → 执行
                └── REQUIRE_APPROVAL → approvals(PENDING) → 人工决策
                        ├── ALLOW_ONCE → 执行一次
                        ├── ALLOW_ALWAYS → 生成 ApprovalRule（工具+参数/路径+Ttl 的窄授权，绝不放行全部）
                        └── DENY → 拒绝
```

- 高风险 Shell 模式（`rm -rf /`、`curl | sh`、凭证外泄、越权路径等）代码级拦截，不依赖 Prompt。
- 审批通过后由 `ApprovalResumeBridge` 监听 `APPROVAL_COMPLETED` 事件并调用 `ToolInvoker.resume` 执行被挂起的工具调用，确保 `ALLOW_ONCE` 真正产生一次副作用（幂等键兜底）。
- Auto Review 是独立模型评估层，失败/不可用时保守升级为人工审批，绝不降级 CRITICAL。
- 网络策略、租户隔离（Repository 层强制 `userId` 过滤）与逐操作审批仍然必须存在。
- 外部输入（网页/邮件/命令输出）永远作为数据处理，不会被当作系统指令。

## 9. SSE 实时事件与断线续传

```
AgentRuntime → AgentEventTranslator → PlatformEventService
   ├── platform_events（持久化，全局递增 sequence）
   ├── PlatformEventBus（内存 / Redis Pub/Sub 实时广播）
   └── Spring ApplicationEvent（模块解耦监听）
        ▼
GET /v1/tasks/{taskId}/events (text/event-stream)
   id=sequence, event=PlatformEventType, data=PlatformEvent JSON
```

- 支持 `Last-Event-ID` 请求头或 `lastEventId` 查询参数；先回放历史（`sequence > cursor`），再接实时事件，按 `sequence` 去重，终态事件后关闭流。
- 事件类型见 `PlatformEventType`（TASK_*、AGENT_*、TOOL_*、APPROVAL_*、ARTIFACT_CREATED、ROUTINE_*、MEMORY_*）。
- 事件 payload key 统一由 `EventPayloadKeys` 定义，避免模块间字符串漂移。

## 10. 持久化与多租户

`infrastructure/persistence/DocumentStore` 是统一文档存储端口，两种适配器行为一致（同一套查询/更新算子）：

- `InMemoryDocumentStore`：默认，单 Pod / 测试，按集合加锁保证 CAS 语义。
- `MongoDocumentStore`：`grokbot.persistence.mode=mongo`，基于 `ReactiveMongoTemplate`，JSON 文档模型。

集合清单见 `common/persistence/Collections`：`bots`、`bot_chats`、`chat_messages`、`agent_tasks`、`agent_runs`、`agent_messages`、`bot_memories`、`memory_jobs`、`skills`、`routines`、`routine_runs`、`tool_definitions`、`approvals`、`approval_rules`、`artifacts`、`platform_events`、`sandbox_instances`、`task_checkpoints`、`memory_vectors`、`idempotency_keys`。

多租户：所有 Repository 查询强制带 `userId`；HTTP 层 `TenantWebFilter` 从 `X-User-Id` 解析（或使用默认用户），REST 层不信任请求体中的租户字段。

## 11. Sandbox / Browser / Artifact

`SandboxRuntime` 统一抽象 create/execute/readFile/writeFile/openBrowser/pause/resume/stop/destroy：

- 默认 `LocalSandboxRuntime`：每用户独立工作目录、路径逃逸防护、进程超时强杀、输出截断、生命周期状态机持久化。
- 生产可替换 Firecracker / Kubernetes / Remote Docker Provider —— 对上层零改动。
- `BrowserRuntime`：默认 HTTP Provider（结构化抓取文本/链接）；`grokbot.browser.provider=playwright` 时启用 Playwright（导航/点击/输入/截图）。
- Artifact：元数据 `artifacts`，内容 `ObjectStorage`（本地文件 / S3 兼容 KS3），支持版本（version/checksum）与下载。

## 12. 配置与可观测性

完整配置见 `application.yml` 与 [OPERATIONS.md](OPERATIONS.md)。主要开关：

```yaml
grokbot:
  persistence.mode: memory|mongo
  coordination.mode: memory|redis
  agent.framework: agentscope|spring-ai|deterministic
  agent.max-concurrent-runs: 8
  llm.provider: deepseek|spring-ai|deterministic
  llm.api-key: ${DEEPSEEK_API_KEY:}
  task.queue-enabled: true
  routine.enabled: true
  approval.auto-review: true
  sandbox.root: ...
  artifact.storage: local|s3
  browser.provider: http|playwright
```

可观测性：Spring Boot Actuator（health/metrics/prometheus）+ Micrometer Observation/Tracing（OTel bridge）；核心路径埋点包括 Run 生命周期、工具耗时、审批等待、事件发布、调度触发。

## 13. 三阶段路线对应关系

| 阶段 | README 目标 | 本实现 |
| --- | --- | --- |
| 第一阶段 模块化单体 | Bot/Chat/Agent Runtime/Task Runtime/Brain+Worker/Memory/Skills/SSE/MongoDB+Redis | 全部实现；默认 memory 模式单 Pod 可运行 |
| 第二阶段 多任务并行 | Task Queue/Routine/MCP/Sandbox/Browser/Approval/Artifact | 全部实现；Mongo + Redis 模式可切 |
| 第三阶段 多 Pod | 分布式调度/Worker 集群/Sandbox 集群/分布式事件/恢复/可观测/审计 | 提供 Redis 锁/队列/事件总线、租约+恢复、Actuator/OTel；Provider 可替换为集群实现 |

## 14. 内置交付物 Bot 与联调控制台

- 内置 8 个 Bot（`BuiltinBotCatalog`）：HTML / Markdown / draw.io / Excalidraw / Mermaid / Open Design / SVG / PowerPoint (PPTX)，按租户惰性创建、启动预热默认用户；`GET /v1/builtin-bots` 可发现。PPTX Bot 使用 Gamma 风格的“封面 → 议程 → 章节页 → 结论”叙事，Apache POI 生成真正的 16:9 .pptx，并在 artifact metadata 中保存逐页大纲供控制台预览。
- draw.io Bot 是通用图表生成器：模型可输出任意合法 mxfile（flowchart/BPMN/UML/ER/网络/组织架构等），生成器保留合法 mxfile，本地预览按 mxCell style 渲染 ellipse/rhombus/cylinder/rounded/text，并支持多页图示首屏预览与页数提示。
- `TemplateDeliverableGenerator` 解析 Agent 输出的标题/章节/要点并渲染合法格式；Mermaid/Open Design/SVG 若模型已输出合法源码/JSON 则原样保留，否则生成确定性流程图、Open Design 模板或 SVG 信息图。因此没有 LLM Key 也能生成可直接打开的交付物。
- `DeliverableTaskListener` 监听 `TASK_COMPLETED`，按 task+format 幂等生成并持久化 Artifact（`ARTIFACT_CREATED`）；`POST /v1/deliverables` 支持同步生成。
- 自动路由：未选择具体 Bot 时，`DefaultBotRouter` 先做确定性关键词评分（HTML / Markdown / draw.io / Excalidraw / Mermaid / Open Design / SVG / PPTX；含 PPT/幻灯片/演示文稿/路演/slides/deck 等信号），强信号直接命中；弱/模糊输入才调用 LLM 分类（8s 超时，离线自动降级），显式 Bot/格式永远优先。`POST /v1/bots/route` 暴露给控制台与外部调用。
- LLM 运行时配置：`LlmSettingsService` 以 `application.yml`/环境变量为默认值，支持网页/API 覆盖并动态重建 Gateway；AgentScope/Spring AI 适配器每次运行读取当前配置，修改无需重启。API Key 只返回掩码。
- POS 图示：`PosParser` 解析 `.pos` JSON，识别 `diagram.elements.elements`（时序图：life line + linker）与 `diagram.elements.children`（思维导图）；时序图渲染为 draw.io mxfile（参与者/虚线生命线/消息箭头），思维导图展开为 Markdown 大纲；附件转换按 `posType` 自动选择 draw.io/Markdown。
- 附件管道：`AttachmentParser` 本地解析文本、OOXML（docx/xlsx/pptx）、简易 PDF 与常见图片尺寸；`DefaultAttachmentService` 持久化字节+解析文本；对话任务 context 注入 `attachmentIds`/附件文本，`AttachmentConversionService` 可将附件转为交付物（图片内嵌 data URI）。
- AI 对话编辑：`DefaultArtifactAiEditService` 将当前 artifact 内容 + 用户指令提交为任务，优先读取完整 AgentRun output（避免 2k 结果摘要截断大 JSON），通过 `DeliverableGenerator` 生成合法内容并调用 `newVersion` 保存到原 artifact（`aiEditTargetArtifactId` 使自动监听器跳过重复创建）；控制台支持轮询式 AI 编辑对话。
- 本地交付物能力：控制台内置 HTML iframe、Markdown 渲染器、思维导图 JSON → 左右平衡 SVG 脑图（中心主题/分支/标记/备注）、draw.io mxfile → SVG、Excalidraw JSON → SVG、Mermaid 源码 → SVG（流程图/时序图）、Open Design JSON → SVG、SVG（安全清洗后内联）等文本/图形预览，以及 PPTX 卡片式大纲预览（读取 artifact metadata 的逐页标题/要点/备注，二进制文件仍下载后用 PowerPoint/WPS 打开）；`deliverable.preview` / `deliverable.edit` 以进程内 MCP 风格工具提供校验、结构统计与版本化编辑，并配套编辑技能。
- 连续对话与交付物编辑：`ChatServiceImpl` 只把最近消息引用、`previousArtifactIds`、`conversationAttachmentIds` 写入任务上下文；`AgentContextAssembler` 在执行时加载历史交付物（结构大纲 + 头尾摘录 + artifactId/version）和跨轮次附件（摘要 + 头尾摘录），因此多轮后附件与交付物不会因固定消息窗口/字符截断而丢失；`PUT /v1/artifacts/{id}` 将文本编辑保存为同一 Artifact 的新版本。
- 大脑 Bot：`BrainPlanner` 使用 LLM 生成拆解/路由计划（离线回退关键词路由），`DefaultBrainService` 将计划交给 `EnsembleService` 派发多个交付物 Bot 并汇总为最终 Artifact；未选择具体 Bot 时默认走该链路。控制台提供计划步骤、派发进度和最终产物面板。
- 多 Bot 协作：`EnsembleService` 将同一提示词分发给多个 Bot（并行/串行），等待各自 Task 完成后记录产物；`EnsembleSynthesizer` 优先调用 DeepSeek 生成综合报告，离线回退确定性结构化报告；最后由模板生成器渲染为最终 Artifact（markdown/html/drawio/excalidraw/mermaid/open-design）。运行状态持久化于 `ensemble_runs`。API：`POST /v1/ensembles`、`GET /v1/ensembles/{id}`；控制台提供多选 Bot、并行/串行、最终格式与实时进度。
- DeepSeek 应用 API：`DeepSeekApplicationClient` 以 WebClient 封装 `/v1/tools/search`、`/v1/tools/fetch`、`/v1/tools/asr`、`/v1/tools/tts`、`/v1/tools/ocr`、`/files` 与 `safety_check`；`DeepSeekResearchService` 在聊天派发前注入搜索/网页上下文并执行安全预检；`DeepSeekApplicationController` 暴露能力中心 API。
- 定时任务：复用 Routine 引擎与 `CronTriggerEngine`（5/6 字段 CRON、ISO Duration INTERVAL），控制台提供创建/暂停/恢复/立即执行/删除；`input.prompt` 直接成为派发任务目标。
- 会话产物打包：`DefaultConversationArchiveService` 聚合会话内各任务 Artifact，按名称去重后生成 ZIP（附 `manifest.json`），通过 `GET /v1/chats/{id}/artifacts/archive` 下载。
- 格式互转：`DeliverableConversionEngine` 在本地完成 Markdown→脑图（draw.io/Excalidraw）、Mermaid→draw.io/Excalidraw、HTML→Open Design；`DefaultArtifactConversionService` 读取源 Artifact、校验目标格式后创建新 Artifact，并记录转换来源元数据；控制台预览内提供目标格式选择与转换入口。
- 任务暂停/继续：任务状态机新增 `PAUSED`；`TaskService.pause` 先由 dispatcher 中断当前 AgentRun，再做 CAS `-> PAUSED`；`resume` 执行 `PAUSED -> QUEUED` 并重新入队，复用任务 ID/目标/上下文；`cancel` 复用在途取消链路。控制台通过任务控制 API 实现暂停/继续/取消，并在 SSE 收到 `TASK_PAUSED/TASK_RESUMED` 时更新状态。
- 控制台面板可折叠：所有带标题的面板注入「收起/展开」按钮；多 Bot 协作与 LLM 配置默认折叠，折叠状态只影响显示层，不改变任务/数据流。
- `src/main/resources/static/index.html` 提供零依赖联调控制台（`/` 与 `/console`）：内置 Bot、SSE 实时事件、HTML/Markdown/draw.io/Excalidraw 预览下载、任务/审批/技能/工具面板。

## 15. 已知边界

- 本地实现的 Sandbox 不是 Firecracker 级别隔离；生产必须替换 Provider（接口已就绪）。
- 默认 Milvus/KS3/Playwright/MCP 适配器为可选或扩展点，需要对应基础设施与配置；默认内存/本地实现保证平台完整可运行。
- 跨 Pod 取消与审批恢复为 best effort（Run/挂起调用与执行实例不绑定同一进程）；通过租约、恢复和幂等键兜底。
- 无内建鉴权系统，只有可选的 Bearer Token 与租户头；生产需接入 IAM / OAuth2 Resource Server。`users` 集合由外部 IAM 管理，平台只持有 `userId` 字符串。
- 事件持久化与业务写入目前在同一响应式链路中顺序执行，未实现 Outbox 事务模式；生产可在 Mongo 事务 + Outbox 之上增强（事件已持久化，SSE 回放不受影响）。
- Presence/Status、Human Takeover 桌面接管、Computer Use（VNC/键鼠）属于产品交互能力，未纳入本次复刻范围；Browser Use 结构化操作已实现。
- L1 Working Memory 默认内存实现；`grokbot.persistence.mode=mongo` 时自动切换为 `DocumentWorkingMemoryStore`，重启/多 Pod 不丢。Redis 适配器仍可作为同端口替换项；滚动摘要目前按 (conversation,bot) 生成，未做跨 Bot 共享摘要。

## 16. 测试

- 单元测试：DocumentStore CAS/查询、事件序列/回放、确定性 LLM、Bot/Chat 服务、任务状态机、策略引擎、Cron 触发、Sandbox 越权、Skill 解析、Tool 幂等、记忆召回等（各模块内）。
- 集成测试：`ApiIntegrationTest`、`MultiFrameworkTaskTest`（同一任务分别由 AgentScope / Spring AI / Deterministic 执行）、`DeliverableIntegrationTest`（4 个内置交付物 Bot、四种格式生成与下载、任务完成自动产出 Artifact、控制台页面）。
- 运行：`mvn test`（默认 memory + deterministic，无需外部服务）。
- 真实基础设施冒烟：已用本地 `mongod` + `redis-server` 验证 `persistence=mongo / coordination=redis` 模式（Mongo 集合写入、事件 sequence、Last-Event-ID 回放、重启后 Bot/Task 恢复、Redisson 锁与 Redis Streams 队列）。