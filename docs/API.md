# REST / SSE API 参考

Base URL: `http://localhost:8080`。所有接口默认从请求头 `X-User-Id` 解析租户（缺省 `demo-user`）；若配置了 `grokbot.security.api-token`，需要 `Authorization: Bearer <token>`。

错误统一为 RFC 7807 `ProblemDetail`，包含稳定 `code`：`NOT_FOUND`(404)、`INVALID_REQUEST`(400)、`CONFLICT`(409)、`POLICY_DENIED`(403)、`APPROVAL_REQUIRED`(409)、`RUNTIME_ERROR`(500)、`INTERNAL_ERROR`(500)。

## 1. 系统

| 方法 | 路径 | 说明 |
| --- | --- | --- |
| GET | `/v1/system/info` | 运行时信息：框架列表、持久化/协调模式、队列/Routine 开关等 |
| GET | `/v1/usage/summary` | 进程级 token 用量汇总（按 source / model 分组，含缓存命中率） |
| GET | `/actuator/health` | 健康检查 |
| GET | `/actuator/metrics` | Micrometer 指标 |

## 2. Bot

| 方法 | 路径 | 说明 |
| --- | --- | --- |
| POST | `/v1/bots` | 创建 Bot |
| GET | `/v1/bots?limit=50&offset=0` | 当前用户 Bot 列表 |
| GET | `/v1/bots/{botId}` | 查询 Bot |
| PATCH | `/v1/bots/{botId}` | 局部更新（name/role/description/systemPrompt/modelId/skillIds/toolIds/config） |
| DELETE | `/v1/bots/{botId}` | 归档（ARCHIVED，不物理删除身份） |

创建示例：

```bash
curl -X POST http://localhost:8080/v1/bots \
  -H 'Content-Type: application/json' -H 'X-User-Id: demo-user' \
  -d '{"name":"Research Bot","role":"research","systemPrompt":"You are a meticulous research agent.","skillIds":["competitor-research"]}'
```

## 3. Chat

| 方法 | 路径 | 说明 |
| --- | --- | --- |
| POST | `/v1/bots/{botId}/chats` | 创建会话（`type=DIRECT|GROUP`，GROUP 传 `participantBotIds`） |
| GET | `/v1/bots/{botId}/chats?limit&offset` | Bot 的会话列表 |
| GET | `/v1/chats?limit&offset` | 当前用户全部会话（侧栏历史） |
| GET | `/v1/chats/{conversationId}` | 会话详情 |
| POST | `/v1/chats/{conversationId}/messages` | 发送用户消息（可带 `attachmentIds`、`reasoningEffort`），返回用户消息 + 每个 Bot 一个 taskId |
| GET | `/v1/chats/{conversationId}/messages?limit&offset` | 会话消息（含异步写入的 assistant 回复） |
| GET | `/v1/chats/{conversationId}/events` | **SSE** 会话级事件流：先回放该会话全部任务的已发生事件，再持续推送；群聊多 Bot、大脑派生子任务自动归并，支持 `Last-Event-ID` 续传 |
| GET | `/v1/chats/{conversationId}/artifacts` | 会话内所有产物列表 |
| GET | `/v1/chats/{conversationId}/artifacts/archive` | 打包下载会话内全部产物（ZIP，含 manifest.json） |

```bash
curl -X POST http://localhost:8080/v1/bots/$BOT_ID/chats -H 'Content-Type: application/json' -d '{"title":"Research chat"}'
curl -X POST http://localhost:8080/v1/chats/$CONV_ID/messages -H 'Content-Type: application/json' \
  -d '{"content":"Prepare a short market update"}'
```

连续对话：对同一 conversationId 继续发送消息即可。平台会把最近消息作为上下文；若该会话此前已产生交付物，还会把上一版产物内容注入后续任务，Bot 默认在上一版基础上继续编辑并输出完整新版本。

会话级 SSE：`GET /v1/chats/{conversationId}/events` 按全局 sequence 归并该会话全部任务的事件（GROUP 会话的每个参与者 Bot 各有一个 task，大脑派生的子任务也复用同一 conversationId），事件顶层的 `botId` / `taskId` 可直接用于区分多 Bot 消息。

```bash
curl -N http://localhost:8080/v1/chats/$CONV_ID/events -H 'X-User-Id: demo-user'
# 断线续传
curl -N 'http://localhost:8080/v1/chats/'$CONV_ID'/events?lastEventId=42' -H 'X-User-Id: demo-user'
```

空闲连接每 15 秒发送一次 `:keep-alive` 注释帧，用于立即刷新响应头并保活；客户端解析时应忽略以 `:` 开头的注释行。

### 推理强度（reasoningEffort）

任务提交与聊天消息都支持可选的 `reasoningEffort`：`minimal` / `low` / `medium` / `high` / `max`，默认 `high`（可用 `grokbot.llm.reasoning-effort` 或 `GROKBOT_LLM_REASONING_EFFORT` 改默认值）。DeepSeek 目前只接受 `high` / `max`，平台会把 `minimal` / `low` / `medium` 归一化为 `high`；其他 OpenAI 兼容端点按原值下发。非法取值返回 `400 INVALID_REQUEST`。

```bash
curl -X POST http://localhost:8080/v1/bots/$BOT_ID/tasks \
  -H 'Content-Type: application/json' \
  -d '{"goal":"分析这份季报","reasoningEffort":"max"}'
```

## 4. Task / Run / SSE

| 方法 | 路径 | 说明 |
| --- | --- | --- |
| POST | `/v1/bots/{botId}/tasks` | 直接提交任务；可指定 `framework`、`priority`、`reasoningEffort`、`idempotencyKey`、`conversationId`、`parentTaskId`、`context` |
| GET | `/v1/tasks?botId&status&limit&offset` | 任务列表 |
| GET | `/v1/tasks/summary` | 当前用户任务计数（running/queued/waitingApproval/succeeded/failed） |
| GET | `/v1/tasks/{taskId}` | 任务详情（状态、attempts、resultSummary、error、lease） |
| GET | `/v1/tasks/{taskId}/children` | 子任务（Agent 委派） |
| GET | `/v1/tasks/{taskId}/runs` | 执行尝试列表（usage 含 contextTokens/recall 指标） |
| GET | `/v1/tasks/{taskId}/context` | 预览下一次运行将收到的装配上下文与 token 指标（调试用） |
| GET | `/v1/tasks/{taskId}/usage` | 任务级 token 用量：输入/输出/缓存/合计/命中率 + 每次 Run 明细 |
| POST | `/v1/tasks/{taskId}/cancel` | 取消（传播到运行中的 Run） |
| POST | `/v1/tasks/{taskId}/retry` | 重试（重置为 RETRYING 后重新入队） |
| GET | `/v1/tasks/{taskId}/events` | **SSE** 任务事件流，支持 `Last-Event-ID` |
| GET | `/v1/chats/{conversationId}/events` | **SSE** 会话事件流（多 Bot / 子任务归并），支持 `Last-Event-ID` |
| GET | `/v1/users/me/events` | 当前用户全局 SSE 事件流 |

SSE 帧格式：

```
id: 42
event: AGENT_THINKING
data: {"eventId":"evt_...","sequence":42,"taskId":"task_...","runId":"run_...","agentId":"...","eventType":"AGENT_THINKING","payload":{"content":"..."},"timestamp":"2026-11-12T08:00:00Z"}

id: 43
event: TOOL_STARTED
data: {...}

id: 44
event: TASK_COMPLETED
data: {...}
```


### 事件类型目录

| 分类 | 事件类型 | 说明 / 关键 payload |
| --- | --- | --- |
| 任务生命周期 | `TASK_CREATED` / `TASK_QUEUED` / `TASK_STARTED` | 创建、入队、开始执行 |
| 任务派发 | `TASK_DISPATCHED` | `workerId`、`leaseExpiresAt`、`framework`、`attempt` |
| 任务状态 | `TASK_STATUS_CHANGED` | `previousStatus` / `status` / `reason`，用于时间线渲染 |
| 任务进度 | `TASK_PROGRESS` | 预留：百分比、当前步骤、阶段 |
| 任务终止 | `TASK_COMPLETED` / `TASK_FAILED` / `TASK_CANCELLED` / `TASK_PAUSED` / `TASK_RESUMED` / `TASK_RETRYING` | 终态与暂停/恢复/重试 |
| 运行 / 步骤 | `RUN_STARTED` / `RUN_STEP_STARTED` / `RUN_STEP_COMPLETED` / `RUN_STEP_FAILED` / `RUN_COMPLETED` | `stepId`、`stepTitle`、`stepIndex` |
| 规划 / 推理 | `AGENT_PLANNED` / `AGENT_THINKING` / `AGENT_REASONING` | 计划摘要、思考、推理片段 |
| 生成文本 | `AGENT_TEXT` | 流式生成文本 chunk |
| Agent 协作 | `AGENT_DELEGATED` / `AGENT_MESSAGE` | 子任务、Agent 间消息 |
| 工具 | `TOOL_STARTED` / `TOOL_COMPLETED` / `TOOL_FAILED` | `toolId`、`arguments`、`result`、`error`、`durationMs` |
| Skill | `SKILL_STARTED` / `SKILL_COMPLETED` / `SKILL_FAILED` | `skillId`、`skillName`、`skillInput` |
| 审批 | `APPROVAL_REQUIRED` / `APPROVAL_COMPLETED` | 工具审批、决策 |
| 交付物 | `DELIVERABLE_GENERATING` / `DELIVERABLE_VALIDATING` / `DELIVERABLE_VALIDATED` / `DELIVERABLE_VALIDATION_FAILED` | `deliverableFormat`、`valid`、`message`、`details`、`qualityScore`、`findings` |
| 交付物修复 | `DELIVERABLE_REPAIR_STARTED` / `DELIVERABLE_REPAIRED` / `DELIVERABLE_REPAIR_FAILED` | `repairAttempt`、`repairAttempts`、`qualityScore`、`message` |
| Token 用量 | `TOKEN_USAGE` | `provider`、`model`、`source`、`promptTokens`、`completionTokens`、`totalTokens`、`cachedTokens`、`cacheMissTokens`、`cacheWriteTokens`、`reasoningTokens`、`cacheHitRate`、`cacheHitPercent`、`estimated` |
| 产物 | `ARTIFACT_CREATED` / `ARTIFACT_VERSION_CREATED` | artifactId、版本、MIME |
| 记忆 | `MEMORY_EXTRACT_REQUESTED` / `MEMORY_EXTRACTED` | 记忆抽取 |
| 定时任务 | `ROUTINE_TRIGGERED` / `ROUTINE_COMPLETED` | 触发与完成 |

前端按事件类型着色：任务/运行/Agent/工具/审批/交付物分别使用不同标签；未知类型归入默认样式，保证向后兼容。

断线续传：

```bash
# 首次
curl -N http://localhost:8080/v1/tasks/$TASK_ID/events
# 重连，从上次收到的 sequence 继续（也可使用 Last-Event-ID 请求头）
curl -N 'http://localhost:8080/v1/tasks/'$TASK_ID'/events?lastEventId=42'
```

### Token 用量事件

| 方法 | 路径 | 说明 |
| --- | --- | --- |
| GET | `/v1/usage/summary` | 进程级汇总（历史接口，含 bySource / byModel） |
| GET | `/v1/usage/overview?limit=100` | 当前用户详细消耗：累计 totals、缓存指标、按模型/来源/Bot/任务/每日分组、最近调用 |
| GET | `/v1/tasks/{taskId}/usage` | 任务级明细与逐 Run 拆分 |

每次模型调用（AgentScope / Spring AI Agent Run，以及内部网关的规划、记忆抽取、自动审查、多 Bot 汇总、交付物修复）都会发布一条 `TOKEN_USAGE` 事件，字段统一为：

```json
{
  "eventType": "TOKEN_USAGE",
  "taskId": "task_abc",
  "runId": "run_def",
  "payload": {
    "provider": "agentscope",
    "model": "deepseek-chat",
    "source": "agent:agentscope",
    "inputTokens": 1280,
    "outputTokens": 360,
    "promptTokens": 1280,
    "completionTokens": 360,
    "totalTokens": 1640,
    "cachedTokens": 1024,
    "cacheHitTokens": 1024,
    "cacheMissTokens": 256,
    "cacheWriteTokens": 0,
    "reasoningTokens": 0,
    "cacheHitRate": 0.8,
    "cacheHitPercent": 80.0,
    "estimated": false,
    "timestamp": "2026-11-18T02:30:00Z"
  }
}
```

- `source` 形如 `agent:agentscope`、`agent:spring-ai`、`gateway:deliverable-repair`、`gateway:ensemble`；
- 无 API Key 时使用确定性模型，数字为字符估算，`estimated=true`；
- 汇总接口返回同样字段，外加 `calls`、`bySource`、`byModel`；
- `/v1/usage/overview` 额外返回 `byBot`、`byTask`、`byDay`（按服务器时区）、`recent`（最近模型调用）、`avgTokensPerCall`、`estimatedPercent`、`cacheMissTokens`、`cacheSavingsTokens` 等字段，控制台「消耗统计」页面直接消费该接口；
- Run 的 `usage` 同时保存 `tokens` 明细与 `promptTokens/completionTokens/totalTokens/cachedTokens/cacheHitRate/modelCalls`，可通过 `GET /v1/tasks/{taskId}/runs` 读取。

```bash
curl -s http://localhost:8080/v1/usage/summary -H 'X-User-Id: demo-user'
curl -s 'http://localhost:8080/v1/usage/overview?limit=100' -H 'X-User-Id: demo-user'
curl -s http://localhost:8080/v1/tasks/$TASK_ID/usage -H 'X-User-Id: demo-user'
```

## 5. 审批

| 方法 | 路径 | 说明 |
| --- | --- | --- |
| GET | `/v1/approvals` | 待审批列表 |
| GET | `/v1/approvals/{approvalId}` | 审批详情 |
| POST | `/v1/approvals/{approvalId}/decision` | 决策：`ALLOW_ONCE` / `ALLOW_ALWAYS` / `DENY` |

```bash
curl -X POST http://localhost:8080/v1/approvals/$APPROVAL_ID/decision \
  -H 'Content-Type: application/json' -d '{"decision":"ALLOW_ONCE","decidedBy":"alice"}'
```

`ALLOW_ALWAYS` 不会生成“永远允许”：服务端会创建带工具、参数模式、路径作用域和 TTL 的 `ApprovalRule`。

## 6. Routine

| 方法 | 路径 | 说明 |
| --- | --- | --- |
| POST | `/v1/routines` | 创建（`triggerType`=`CRON|INTERVAL|WEBHOOK|EVENT`） |
| GET | `/v1/routines` | 列表 |
| GET | `/v1/routines/{routineId}` | 详情 |
| PUT | `/v1/routines/{routineId}` | 更新名称/Bot/触发表达式/时区/提示词（部分字段可空） |
| POST | `/v1/routines/{routineId}/pause` | 暂停 |
| POST | `/v1/routines/{routineId}/resume` | 恢复 |
| POST | `/v1/routines/{routineId}/trigger` | 手动触发 |
| GET | `/v1/routines/{routineId}/runs` | 执行记录 |
| DELETE | `/v1/routines/{routineId}` | 删除 |
| POST | `/v1/routines/webhooks/{routineId}` | Webhook 触发（`X-Routine-Token` 校验） |

```bash
# 每天 09:00（Asia/Shanghai）执行技能
curl -X POST http://localhost:8080/v1/routines -H 'Content-Type: application/json' \
  -d '{"name":"Daily health","botId":"'$BOT_ID'","skillId":"weekly-account-health","triggerType":"CRON","triggerExpression":"0 0 9 * * *","timezone":"Asia/Shanghai"}'
```

会话打包：`GET /v1/chats/{conversationId}/artifacts/archive` 返回 `application/zip`，包含所有产物文件与 `manifest.json`（artifactId/taskId/format/mime/size）；控制台「连续对话」面板提供「打包下载产物 (N)」。

## 7. DeepSeek 全家桶应用 API

平台代理 DeepSeek 官方应用 API（需在「大模型配置」中配置 DeepSeek API Key；默认 `deepseek-flash`）：

| 方法 | 路径 | 说明 |
| --- | --- | --- |
| GET | `/v1/deepseek/status` | 配置状态、模型、Base URL 与已开放能力 |
| POST | `/v1/deepseek/search` | 联网搜索（`query`、`count`、`need_content`），返回结构化结果 |
| POST | `/v1/deepseek/fetch` | 阅读链接（`url`），返回标题 + Markdown 正文 |
| POST | `/v1/deepseek/safety/check` | `safety_check: high` 输入安全检查；返回允许/拒绝 |
| POST | `/v1/deepseek/asr` | multipart 音频转文字（WAV / Ogg Opus） |
| POST | `/v1/deepseek/tts` | 文本转语音（`voice_id` stella/tide、`format` wav/pcm），流式返回音频 |
| POST | `/v1/deepseek/ocr` | multipart OCR（PDF/Office/图片，按页返回） |
| POST | `/v1/deepseek/files` | 上传 Files API，返回 `file_id`（`user_data` / 文本识别用途） |

对话集成：`POST /v1/chats/{id}/messages` 支持 `webSearch`、`readUrl`、`safetyCheck` 布尔字段；开启后服务端先调用 DeepSeek Search/Fetch/Safety，把搜索结果、网页正文和引用来源注入任务目标，再派发 Bot。

自动联网：即使不传上述字段，包含「新闻 / 热点 / 最新 / 最近 / 实时 / 搜索 / 查询 / news / latest」等意图的请求会自动执行 DeepSeek 联网搜索 + 网页正文抓取，并在任务 goal 顶部注入「实时资料获取成功」说明与来源，避免模型误调用被白名单拦截的 HTTP 工具。

HTTP 工具白名单：`grokbot.tool.http.allowed-hosts` 已加入 DeepSeek、AIHOT、HN、DuckDuckGo、TechCrunch、Reuters、The Verge、Ars Technica、VentureBeat、OpenAI、Anthropic、DeepMind 等新闻源；仍建议以 DeepSeek Search/Fetch 作为主路径。

## 7. Skill / Memory / Tool

| 方法 | 路径 | 说明 |
| --- | --- | --- |
| GET | `/v1/skills` | 技能列表（classpath + 文件系统加载） |
| GET | `/v1/skills/{skillId}` | 技能详情 |
| POST | `/v1/skills/reload` | 重新加载技能目录 |
| POST | `/v1/skills/drafts` | Teach by Demonstration：用录制的操作步骤生成**禁用**的技能草稿，人工复核后启用 |
| GET | `/v1/skills/{skillId}/markdown` | 导出 Markdown + YAML 技能文档 |
| POST | `/v1/skills/{skillId}/render` | 渲染技能为 Agent 目标（输入校验） |
| GET | `/v1/memories?botId&text&limit` | 记忆召回（排序 + MMR 多样性 + 压缩） |
| POST | `/v1/memories` | 写入记忆（同内容自动合并、刷新置信度/确认时间） |
| DELETE | `/v1/memories?botId&projectId` | 按作用域遗忘 |
| GET | `/v1/memories/all?botId&limit&offset` | 管理列表（含过期项） |
| GET | `/v1/memories/{memoryId}` | 单条记忆详情 |
| DELETE | `/v1/memories/{memoryId}` | 删除单条记忆（含向量与 L1） |
| POST | `/v1/memories/{memoryId}/pin?pinned=true` | 固定/取消固定记忆（固定项不受重要度阈值限制） |
| GET | `/v1/tools?category` | 工具列表 |
| GET | `/v1/tools/{toolId}` | 工具定义 |
| POST | `/v1/tools/{toolId}/invoke` | 直接调用工具（受同一策略/审批约束） |
| POST | `/v1/tools/{toolId}/enabled?enabled=false` | 启用/禁用工具 |

技能草稿示例：

```bash
curl -X POST http://localhost:8080/v1/skills/drafts -H 'Content-Type: application/json' -d '{
  "name":"Check invoice status",
  "description":"Look up an invoice in the billing portal",
  "steps":[
    {"action":"navigate","value":"https://billing.example.com"},
    {"action":"type","selector":"#invoice-id","value":"{{invoiceId}}"},
    {"action":"click","selector":"#search-submit"},
    {"action":"extract","selector":"#invoice-status"}
  ],
  "rules":["Never change invoice state automatically"]
}'
```

草稿会写入 `safety_policy.requires_approval=true`、`review_status=pending` 且 `enabled=false`；确认 Selector 与审批边界后再启用。

## 7.1 第三方 MCP 服务器安装（SSE / Streamable HTTP / stdio）

| 方法 | 路径 | 说明 |
| --- | --- | --- |
| GET | `/v1/mcp/servers` | 已安装的 MCP 服务器（含 `status`、`toolCount`、`lastError`） |
| POST | `/v1/mcp/servers` | 安装并同步（`transport=sse\|http\|stdio`；stdio 需服务端开启） |
| POST | `/v1/mcp/servers/{id}/sync` | 重新连接并刷新工具 |
| DELETE | `/v1/mcp/servers/{id}` | 断开连接、移除工具并删除定义 |

```bash
# Streamable HTTP（MCP 2025 规范推荐）
curl -X POST http://localhost:8080/v1/mcp/servers \
  -H 'Content-Type: application/json' -H 'X-User-Id: demo-user' \
  -d '{"name":"filesystem","transport":"http","url":"https://example.com/mcp"}'

# 旧版 SSE
curl -X POST http://localhost:8080/v1/mcp/servers \
  -H 'Content-Type: application/json' \
  -d '{"name":"legacy","transport":"sse","url":"https://example.com/sse"}'
```

- `transport` 支持 `http`（Streamable HTTP，别名 `streamable-http`）、`sse`、`stdio`；

- 安装后的工具出现在 `GET /v1/tools`（category=MCP），调用与内置工具一样经过 PolicyEngine / 审批 / 审计；
- 连接失败不会阻止安装，记录返回 `status=ERROR` 与 `lastError`，可稍后同步；
- `stdio` 会启动本地进程，默认拒绝；需要显式设置 `grokbot.tool.mcp.allow-stdio-install=true`；
- 定义持久化在 `grokbot.tool.mcp.install-file`（默认 `./data/mcp-servers.json`），重启后自动重连。

## 7.2 第三方技能安装

| 方法 | 路径 | 说明 |
| --- | --- | --- |
| POST | `/v1/skills/install` | 安装 Markdown + YAML 技能（`{"markdown": "..."}`） |
| GET | `/v1/skills/installed` | 已安装技能（仅管理目录下的文件） |
| DELETE | `/v1/skills/{skillId}` | 删除已安装技能并注销（内置技能不可删） |

```bash
curl -X POST http://localhost:8080/v1/skills/install \
  -H 'Content-Type: application/json' \
  -d '{"markdown":"---\nname: 周报助手\ndescription: 生成结构化周报\n---\n\n# 步骤\n1. 汇总进展\n2. 列出风险"}'
```

技能写入 `grokbot.skills.install-dir`（默认 `./skills`），重启后由技能加载器自动恢复；非法 Markdown/YAML 返回 400。

## 7.3 自定义 HTTP 工具

| 方法 | 路径 | 说明 |
| --- | --- | --- |
| GET | `/v1/tools/custom` | 已安装的自定义工具 |
| POST | `/v1/tools/custom` | 安装工具（名称、方法、URL 模板、headers、body、schema、risk） |
| PUT | `/v1/tools/custom/{id}` | 更新工具 |
| POST | `/v1/tools/custom/{id}/enabled?enabled=false` | 启用 / 禁用 |
| DELETE | `/v1/tools/custom/{id}` | 删除并注销 |

```bash
curl -X POST http://localhost:8080/v1/tools/custom \
  -H 'Content-Type: application/json' \
  -d '{
    "name": "weather",
    "description": "查询城市天气",
    "method": "GET",
    "url": "https://api.example.com/weather?city={{city}}",
    "headers": {"X-Tenant": "{{tenant}}"},
    "bodyTemplate": "",
    "inputSchema": {"type":"object","properties":{"city":{"type":"string"},"tenant":{"type":"string"}},"required":["city"]},
    "risk": "HIGH"
  }'
```

- URL / headers / body 支持 `{{argument}}` 占位符（URL 值自动 URL 编码）；
- 工具注册为 `category=CUSTOM`，调用与内置工具一样经过 PolicyEngine / 审批 / 幂等 / 审计；
- 默认风险等级 `HIGH`，可在安装时调整；
- 定义持久化在 `grokbot.tool.custom.install-file`（默认 `./data/custom-tools.json`）。

## 7.4 知识库

| 方法 | 路径 | 说明 |
| --- | --- | --- |
| GET | `/v1/knowledge-bases` | 当前用户的知识库 |
| POST | `/v1/knowledge-bases` | 新建（`{"name":"产品手册","description":"..."}`） |
| GET/DELETE | `/v1/knowledge-bases/{id}` | 详情 / 删除（同时删除文档链接） |
| POST | `/v1/knowledge-bases/{id}/documents` | multipart 上传文档（自动解析文本） |
| GET | `/v1/knowledge-bases/{id}/documents` | 文档列表 |
| DELETE | `/v1/knowledge-bases/{id}/documents/{documentId}` | 移除文档 |

对话时传 `knowledgeBaseId`，平台会把该知识库所有文档作为附件注入上下文（与普通附件共用 token 预算）：

```bash
curl -X POST http://localhost:8080/v1/knowledge-bases \
  -H 'Content-Type: application/json' -d '{"name":"产品手册"}'

curl -X POST http://localhost:8080/v1/knowledge-bases/$KB_ID/documents \
  -F 'file=@products.md;type=text/markdown'

curl -X POST http://localhost:8080/v1/chats/$CONV_ID/messages \
  -H 'Content-Type: application/json' \
  -d '{"content":"根据知识库说明支持渠道","knowledgeBaseId":"'$KB_ID'"}'
```

## 7.5 交付物在线分享

| 方法 | 路径 | 说明 |
| --- | --- | --- |
| POST | `/v1/artifacts/{artifactId}/share` | `{"mode":"local"}`（默认）或 `"s3"`，返回 `url` |
| GET | `/v1/artifacts/{artifactId}/shares` | 已有分享链接 |
| DELETE | `/v1/artifacts/{artifactId}/shares/{token}` | 撤销 |
| GET | `/share/{token}` | 公开访问（无需租户头） |

- 默认 `local`：返回 `{public-base-url}/share/{token}`，由本服务直接输出产物；
- `s3`：将产物复制到对象存储并返回 `{s3-public-base-url}/public/...`，需要 `grokbot.artifact.storage=s3` 且配置公网前缀；
- 公开响应带 `Content-Security-Policy: sandbox`、`nosniff`，HTML/SVG 也不会在应用源上执行脚本。

## 7.6 会话历史与分享

| 方法 | 路径 | 说明 |
| --- | --- | --- |
| GET | `/v1/chats?limit=20` | 全部会话，按更新时间倒序 |
| GET | `/v1/chats/{id}/messages` | 历史消息 |
| POST | `/v1/chats/{id}/share` | 生成只读分享链接 |
| GET | `/v1/chats/{id}/shares` | 已有分享链接 |
| DELETE | `/v1/chats/{id}/shares/{token}` | 撤销 |
| GET | `/share/chat/{token}` | 公开只读 HTML 会话页（无需租户头） |

分享页只输出转义后的纯文本消息，带 `Content-Security-Policy`（`default-src 'none'`），不加载脚本；链接为 capability token，公网部署请配合域名与网关限流。

## 8. Artifact

| 方法 | 路径 | 说明 |
| --- | --- | --- |
| POST | `/v1/artifacts` | 以 base64 创建 artifact（name/mimeType/type/base64Content） |
| GET | `/v1/artifacts?taskId&botId&limit&offset` | 列表 |
| GET | `/v1/artifacts/{artifactId}` | 元数据 |
| GET | `/v1/artifacts/{artifactId}/content` | 下载内容 |
| GET | `/v1/artifacts/{artifactId}/conversions` | 列出当前交付物可转换的目标格式（Markdown ↔ 思维导图 / PPTX 等） |
| POST | `/v1/artifacts/{artifactId}/conversions` | 本地格式转换，生成新 Artifact（`targetFormat`、`title`） |
| PUT | `/v1/artifacts/{artifactId}` | 手动编辑文本交付物（正文 `content`，生成同 ID 新版本） |
| POST | `/v1/artifacts/{artifactId}/ai-edits` | 通过 AI 指令编辑交付物（异步任务，返回 `editId/taskId/baseVersion/status`） |
| GET | `/v1/artifacts/{artifactId}/ai-edits/{editId}` | 查询 AI 编辑进度；完成后 `newVersion` 指向同一 artifactId 新版本 |
| POST | `/v1/artifacts/{artifactId}/versions` | 创建新版本（base64Content） |

交付物 metadata 会记录质检与修复信息：`qualityScore`（0–100）、`qualityFindings`（问题数）、`repairAttempts`（修复轮数）、`repaired`（是否经过修复）。结构校验失败或存在阻断级质量问题时，平台会带着行号与修复提示自动请求模型修复并重新渲染，最多 `grokbot.deliverable.repair.max-attempts` 轮；无可用模型时保持原有失败行为。

AI 编辑示例：

    POST /v1/artifacts/art_xxx/ai-edits
    {"instruction":"把标题改短，并增加 FAQ 章节"}

    GET /v1/artifacts/art_xxx/ai-edits/aiedit_xxx
    // status=RUNNING|SUCCEEDED|FAILED；成功后 version 增加，editedBy=ai，aiTaskId 可追溯

AI 编辑任务会携带 `aiEditTargetArtifactId` 上下文，自动交付物监听器会跳过该任务，因此不会产生重复产物；文字内容保存为原 artifact 的新版本。

格式转换矩阵（本地完成，无需 LLM）：

| 源格式 | 目标格式 | 效果 |
| --- | --- | --- |
| Markdown | 思维导图 | 按标题层级、列表缩进和引用备注生成 XMind 风格脑图（中心主题/分支/备注/标记） |
| 思维导图 | Markdown | 中心主题 → `#`，一级分支 → `##`，深层主题 → 标题或列表，保留备注 |
| Markdown | PowerPoint | 按 `#` 标题、`---` 分页与 `##` 章节生成真实 16:9 .pptx（封面/议程/章节页/讲者备注） |
| PowerPoint | Markdown | 读取 .pptx 幻灯片标题、要点与讲者备注，还原 Markdown 大纲 |
| Markdown | draw.io / Excalidraw | 标题/列表层级解析为脑图（节点+连线，XMind 平衡布局） |
| 思维导图 | draw.io / Excalidraw | 树结构与标记转换为可编辑图形 |
| 系统架构图 | draw.io | 生成可继续拖拽编辑的 mxfile（区域容器 + 节点 + 连线） |
| 系统架构图 | SVG | 生成可直接嵌入文档/网页的独立 SVG |
| Mermaid | draw.io / Excalidraw | flowchart / sequenceDiagram 转换为可编辑图形 |
| HTML | Open Design | 提取 title/h1/h2/列表/按钮，生成 Open Design JSON 设计稿 |

示例：

    GET /v1/artifacts/art_xxx/conversions
    // {"sourceFormat":"markdown","targets":[{"format":"mindmap","label":"思维导图"},{"format":"pptx","label":"PowerPoint 演示文稿"}, ...]}

    POST /v1/artifacts/art_xxx/conversions
    {"targetFormat":"mindmap","title":"产品规划脑图"}

    POST /v1/artifacts/art_xxx/conversions
    {"targetFormat":"pptx","title":"产品规划汇报"}

    POST /v1/artifacts/art_pptx/conversions
    {"targetFormat":"markdown"}

转换结果会记录 `generator=conversion`、`convertedFromArtifactId`、`convertedFromFormat` 元数据，并出现在最近产物中；PPTX 转换还会记录 `slideCount`、`slides` 与 `outline`。

## 9. Sandbox

| 方法 | 路径 | 说明 |
| --- | --- | --- |
| POST | `/v1/sandboxes` | 创建/复用沙箱 |
| GET | `/v1/sandboxes` | 当前用户沙箱 |
| GET | `/v1/sandboxes/{sandboxId}` | 详情（状态、workspacePath） |
| POST | `/v1/sandboxes/{sandboxId}/commands` | 执行命令（`command`、`workingDirectory`、`timeoutSeconds`、`environment`） |
| DELETE | `/v1/sandboxes/{sandboxId}` | 销毁（清理工作目录） |

```bash
curl -X POST http://localhost:8080/v1/sandboxes -H 'Content-Type: application/json' -d '{}'
curl -X POST http://localhost:8080/v1/sandboxes/$SANDBOX_ID/commands \
  -H 'Content-Type: application/json' -d '{"command":"ls -la && echo ok"}'
```

## 10. 内置交付物 Bot 与交付物生成

平台内置 **10 个交付物 Bot**：HTML、Markdown、思维导图、系统架构图、draw.io、Excalidraw、Mermaid、Open Design、SVG、PowerPoint (PPTX)，启动时（及租户首次访问）自动创建。

- **思维导图 Bot**：参考 XMind 的信息组织方式，输出 `.mindmap.json`（中心主题、多级分支、备注、标签、标记、主题色板与跨主题关联线）；控制台以本地 SVG 渲染平衡布局脑图，支持预览、下载与转换为 Markdown/draw.io/Excalidraw；同时兼容 XMind 导出的 `content.json`（`rootTopic` 结构）；

- **系统架构图 Bot**：输出可编辑的 `.architecture.json`（C4 / 分层架构：groups/nodes/edges，支持 5 套主题、自动布局与 manual 坐标）；控制台以本地 SVG 渲染，支持 JSON 手动编辑、AI 对话编辑、导出 draw.io / SVG；参考 C4、Structurizr、D2、PlantUML、draw.io、Excalidraw 等开源表达方式。详见 [docs/ARCHITECTURE-BOT.md](ARCHITECTURE-BOT.md)。
- **draw.io Bot**：通用图表，不限架构图；支持 flowchart、BPMN、swimlane、UML（类/组件/部署/时序/用例/状态）、ER、网络拓扑、机架、组织架构、思维导图、线框图、平面图、甘特图等 draw.io 可绘制的图表；合法 mxfile 原样保存，多页文件控制台显示页数并预览第 1 页；

- **Mermaid Bot**：生成 `.mmd` Mermaid 源码（flowchart/sequenceDiagram/classDiagram/stateDiagram/gantt 等），控制台本地渲染；
- **Open Design Bot**：生成 `.open-design.json`（Open Design v1：canvas/theme/elements），控制台本地 SVG 渲染 UI 设计稿；
- **SVG Bot**：生成可直接打开和编辑的 `.svg` 矢量图，控制台本地渲染并支持 AI/手动修改；
- **PPTX Bot**：支持 5 种模板（`aurora/executive/tech/editorial/creative`）、7 套主题、自动图标、封面/结束页插画；请求 metadata 支持 `pptTemplate`、`pptTheme`、`pptAccent`、`pptIcons`、`pptIllustrations`、`pptAssets`；异步会话的 message metadata 会经 task context 透传；外部 MCP/技能可把图片转为 base64/data URI 通过 `pptAssets` 交接（渲染器不访问网络）；详见 [docs/PPTX-DESIGN.md](PPTX-DESIGN.md)。
- 文本格式支持 AI 生成、预览、手动编辑、AI 对话修改与附件转换；PPTX 支持 AI 生成、卡片式大纲预览和下载，二进制演示文稿不进入文本编辑器。

| 方法 | 路径 | 说明 |
| --- | --- | --- |
| GET | /v1/builtin-bots | 当前租户的内置交付物 Bot（格式、MIME、示例 Prompt） |
| GET | /v1/deliverables/formats | 支持的格式与对应 Bot |
| POST | /v1/deliverables | 同步生成交付物并落库为 Artifact |
| POST | /v1/bots/route | 未选择 Bot 时，根据用户输入自动分析并返回最合适的内置 Bot / 格式 |

自动路由示例：`POST /v1/bots/route`，body `{"prompt":"画一个系统架构图"}`，返回 `{botId, botName, format:"drawio", confidence, reason, signals}`。显式传入 `format` 或 `botId` 时优先按显式值路由。未指定 Bot/格式调用 `POST /v1/deliverables` 时，后端也会用同一路由逻辑选择格式。

同步生成后通过 GET /v1/artifacts/{artifactId}/content 下载；异步会话（POST /v1/chats/{id}/messages）在任务完成后自动生成对应格式 Artifact，可用 GET /v1/artifacts?taskId=... 查询。

PPT 设计选项示例：

```bash
curl -X POST http://localhost:8080/v1/deliverables \
  -H 'Content-Type: application/json' -H 'X-User-Id: demo-user' \
  -d '{
    "format": "pptx",
    "title": "产品发布",
    "prompt": "生成一份面向管理层的新产品发布 PPT",
    "metadata": {
      "pptTemplate": "executive",
      "pptTheme": "corporate",
      "pptIcons": true,
      "pptIllustrations": true
    }
  }'
```

异步会话同样支持：`POST /v1/chats/{id}/messages` 的 `metadata` 可携带上述 `ppt*` 键，平台会写入 task context 并在任务完成后传给 PPTX 渲染器。

## 11. 多 Bot 协作（并行 / 串行 → 汇总交付）

同一提示词可同时交给多个 Bot 执行（并行或串行），平台等待全部完成后汇总各自输出，再生成一份最终交付物。

| 方法 | 路径 | 说明 |
| --- | --- | --- |
| POST | /v1/ensembles | 启动一次多 Bot 运行 |
| GET | /v1/ensembles/{ensembleId} | 查询进度、参与 Bot 状态与最终 Artifact |
| GET | /v1/ensembles?limit=20 | 当前租户的汇总运行列表 |

请求示例：

    POST /v1/ensembles
    {
      "prompt": "生成多 Agent 平台 v1.0 发布说明，覆盖亮点、架构与升级步骤",
      "title": "v1.0 发布汇总",
      "botIds": ["<html-bot-id>", "<markdown-bot-id>", "<drawio-bot-id>"],
      "mode": "parallel",
      "aggregationFormat": "markdown"
    }

返回 `{ensembleId, status:"RUNNING", participants:[{botId,botName,format,taskId,status}]}`；轮询 `GET /v1/ensembles/{ensembleId}` 直到 `status=SUCCEEDED`，最终产物字段为 `finalArtifactId / finalFileName / finalMimeType / summary`。

- `mode`：`parallel`（默认）或 `serial`（按 botIds/formats 顺序逐个执行）；参与 Bot 与 `aggregationFormat` 支持全部 10 种交付格式。
- 参与方：传 `botIds`；或传 `formats`（自动匹配内置 Bot）；都不传则使用全部 10 个内置交付物 Bot。
- `aggregationFormat`：最终 Artifact 格式（markdown/mindmap/html/drawio/excalidraw/pptx 等，默认 markdown）。
- 汇总优先调用 DeepSeek 生成综合报告；无 Key/模型失败时使用确定性结构化报告，保证最终产物始终可生成。
- 单个参与者失败不会阻断汇总（报告中标注失败）；全部失败时运行状态为 FAILED。

## 12. 联调 & 测试控制台

启动后访问 http://localhost:8080/ （或 /console）即可使用离线单页控制台：系统状态、10 个内置交付物 Bot、SSE 实时事件、交付物预览/下载、格式互转、任务/审批/技能/工具面板。页面无 CDN 依赖，可离线使用。

## 13. 大模型（LLM）运行时配置

控制台可直接修改 Provider / Base URL / 模型 / API Key / Temperature / Max Tokens；缺省值来自配置文件。修改即时生效（不重启应用，进程内覆盖；应用重启后回到配置文件默认值），API Key 只返回掩码。

| 方法 | 路径 | 说明 |
| --- | --- | --- |
| GET | /v1/settings/llm | 当前生效配置（含来源 file/web、activeGateway、掩码 Key） |
| PUT | /v1/settings/llm | 保存运行时覆盖；apiKey 留空表示保持当前 Key |
| POST | /v1/settings/llm/reset | 恢复 application.yml / 环境变量默认值 |

## 14. 大脑 Bot 协调（默认）

未选择具体 Bot 时默认由大脑 Bot 协调：LLM 拆解任务 → 选择并派发一个/多个交付物 Bot → 汇总为最终交付物。

| 方法 | 路径 | 说明 |
| --- | --- | --- |
| POST | /v1/brain/runs | 启动协调运行，返回 brainRunId、plan（格式/步骤/模式）与派发进度 |
| GET | /v1/brain/runs/{brainRunId} | 查询计划、各参与 Bot 状态与最终 Artifact |
| GET | /v1/brain/runs?limit=20 | 最近的大脑海协调运行 |

请求示例：

    POST /v1/brain/runs
    {"prompt":"为多 Agent 平台生成发布说明，覆盖亮点、架构和升级步骤",
     "aggregationFormat":"html"}

`plan.usedModel=true` 表示计划由 LLM 生成；失败/离线时回退确定性计划（关键词路由 + 补充格式）。

## 15. 本地交付物 MCP 工具与编辑技能

平台内置两个**进程内（local/in-process）MCP 风格工具**，无需外部 Viewer、MCP 进程或网络：

| 工具 ID | 说明 | 主要参数 |
| --- | --- | --- |
| `deliverable.preview` | 校验并返回 HTML/Markdown/思维导图/draw.io/Excalidraw/Mermaid/Open Design/SVG/PPTX 大纲的标题、结构统计与本地预览信息 | `artifactId` 或 `content` + 可选 `format` |
| `deliverable.edit` | 编辑文本交付物并保存为同一 artifactId 的新版本；保存前自动校验 | `artifactId`、`content` 或 `find`+`replace`、`note` |

调用示例：

    POST /v1/tools/deliverable.preview/invoke
    {"arguments":{"artifactId":"art_xxx"}}

    POST /v1/tools/deliverable.edit/invoke
    {"arguments":{"artifactId":"art_xxx","find":"# 旧标题","replace":"# 新标题","note":"标题修订"}}

四个编辑技能已安装到 `skills/`：`deliverable-edit-html`、`deliverable-edit-markdown`、`deliverable-edit-drawio`、`deliverable-edit-excalidraw`，其 `required_tools` 均引用上述两个工具。

控制台本地预览：HTML 使用沙箱 iframe；Markdown 本地渲染；draw.io mxfile 解析为本地 SVG（节点/连线/标签）；Excalidraw JSON 解析为本地 SVG（矩形/椭圆/菱形/箭头/文本），均不依赖外部 CDN。

## 16. 附件上传、解析与转交付物

支持在 AI 对话中上传附件；附件会在服务端本地解析为文本/图片元数据，并自动注入 Bot 上下文。

| 方法 | 路径 | 说明 |
| --- | --- | --- |
| POST | `/v1/attachments` | multipart 上传（字段 `file`），返回解析后的 kind/summary/textPreview/metadata |
| GET | `/v1/attachments/{attachmentId}` | 附件元数据与文本预览 |
| GET | `/v1/attachments/{attachmentId}/content` | 下载/预览原始附件（图片可直接内嵌预览） |
| POST | `/v1/attachments/{attachmentId}/deliverables` | 将附件转换为交付物（`format`、`title`） |

支持格式：

- 文本：txt / md / markdown / csv / json / xml / yaml / html / js / ts / java / py / sql / log 等；
- Office：docx / xlsx / pptx（本地解析 OOXML）；PDF（基础文本抽取）；
- **POS 图示：`.pos`（JSON）**，自动识别为时序图或思维导图；时序图建议转 draw.io，思维导图建议转 Markdown；
- 图片：png / jpg / jpeg / gif / webp，解析尺寸，控制台显示缩略图；
- 矢量：svg 按文本解析并建议转 SVG 交付物；
- 单文件上限 20MB。

对话示例：

    POST /v1/chats/conv_xxx/messages
    {"content":"请根据附件生成摘要","attachmentIds":["att_xxx"]}

附件解析文本会追加到任务 goal/context（`attachmentIds`），因此交付物 Bot 与大脑 Bot 都能使用附件内容。图片附件以元数据（名称/类型/尺寸）进入上下文；具体图像理解取决于当前模型是否支持视觉输入。

POS 附件示例：

    POST /v1/attachments  (multipart: file=用户登录注册时序图.pos)
    # => kind=pos, metadata.posType=sequence, metadata.suggestedFormat=drawio

    POST /v1/attachments/att_xxx/deliverables
    {}  // format 为空时按附件建议格式自动选择
    # => 用户登录注册时序图.drawio（含参与者/消息/生命线）

    # 思维导图 .pos 自动 => Markdown 大纲（保留完整层级）

附件转交付物示例：

    POST /v1/attachments/att_xxx/deliverables
    {"format":"markdown","title":"附件整理"}

文本附件会保留正文；图片附件会生成内嵌 data URI 的 HTML/Markdown 交付物，便于本地预览。

## 17. 契约基线

- 请求/响应用 Java record 序列化，时间统一 ISO-8601 UTC。
- `grokbot` 的默认离线模式
- `llm.provider=deterministic`、`persistence=memory`、`coordination=memory` 下所有接口均可工作，便于本地联调。
- 返回列表统一为 `{"items":[...],"total":N,"nextOffset":null}`。