# 运行、配置与运维手册

## 1. 环境要求

- JDK 21+
- Maven 3.9+
- 可选：MongoDB 7、Redis 7、Docker（用于 docker-compose）
- 默认配置不需要任何外部服务；模型默认走 **DeepSeek**，API Key 从环境变量 `DEEPSEEK_API_KEY` 读取。没有 Key 时平台自动降级为确定性离线模型，所有功能仍可演示与测试。

## 2. 本地启动

```bash
# 离线单 Pod 模式（内存持久化 + 进程内协调 + 确定性模型）
mvn -DskipTests package
java -jar target/autobot-platform-1.0.0-SNAPSHOT.jar

# 或开发模式
mvn spring-boot:run
```

验证：

```bash
curl http://localhost:8080/actuator/health
curl http://localhost:8080/v1/system/info
```

真实 DeepSeek 联调已验证（2026-11，模型 `deepseek-flash`）：启动日志输出 `LLM gateway: provider=deepseek ... (DeepSeek)`；AgentScope 与 Spring AI 任务均成功（单任务约 8–46 秒）；HTML/Markdown/draw.io/Excalidraw 四种交付物全部生成并通过格式校验；SSE 实时事件流与自动 Artifact 落库正常。

打开浏览器访问 **http://localhost:8080/**（或 `/console`）即可使用内置的联调 & 测试控制台：查看 4 个内置交付物 Bot、发起会话、实时查看 SSE 事件、预览/下载 HTML/Markdown/draw.io/Excalidraw 产物，以及审批、技能、工具和系统信息面板。控制台面板支持「收起/展开」，「多 Bot 协作」与「大模型（LLM）配置」默认折叠；任务运行中可在任务表、任务详情或 SSE 面板使用「暂停 / 继续 / 取消任务」；「定时任务」页支持 CRON/INTERVAL 定时并立即执行；「DeepSeek 能力」页支持联网搜索、阅读链接、内容安全、ASR/TTS、OCR 与文件上传，聊天首轮/续聊可开启联网搜索、阅读链接、安全审核；新闻/热点/最新类请求会自动联网，无需手动勾选；`grokbot.tool.http.allowed-hosts` 已预置主流 AI 新闻源。连续对话面板可「打包下载产物」；交付物预览内可用「格式转换」将 Markdown 转脑图、Mermaid 转 draw.io/Excalidraw、HTML 转 Open Design；「发起联调」支持上传附件（含 `.pos` 时序图/思维导图），解析后作为 AI 上下文；也可直接「附件转交付物」。显式选择交付物 Bot 并异步执行后，可使用「连续对话」面板继续多轮编辑；预览弹窗中的「编辑内容」可直接修改正文并保存为同一产物新版本；也可点「AI 编辑」，用自然语言指令让 Bot 修改并自动保存为新版本（支持连续多轮）；draw.io/Excalidraw/Mermaid/Open Design/SVG 使用本地预览，Markdown/HTML 也完全本地渲染，不访问外部 Viewer；draw.io 支持任意 mxfile 图表（BPMN/UML/ER/网络/组织架构等），多页文件显示第 1 页与页数。`deliverable.preview` / `deliverable.edit` 两个本地 MCP 工具可在工具页直接调试。

## 3. 切换到真实 Agent 框架

Agent 层同时适配 **AgentScope Java 2.0.4** 与 **Spring AI 2.0.2**。任务可以通过 `framework` 字段单独指定，也可以通过全局配置切换默认值。

### 3.1 AgentScope（默认）

```yaml
grokbot:
  agent.framework: agentscope
```

- 每个 Run 构造独立的 `io.agentscope.core.ReActAgent`，原生事件通过 `AgentScopeEventTranslator` 转为平台事件。
- 未配置 API Key 时使用确定性 `Model`，ReAct 循环真实执行但输出可重复。
- 真实模型（默认 DeepSeek，OpenAI 兼容端点）：

```bash
export DEEPSEEK_API_KEY=sk-...      # 平台默认读取该环境变量
mvn spring-boot:run
```

```yaml
grokbot:
  llm:
    provider: deepseek              # deepseek | spring-ai | deterministic
    api-key: ${DEEPSEEK_API_KEY:}   # 也可以显式用 GROKBOT_LLM_API_KEY 覆盖
    base-url: https://api.deepseek.com
    model: deepseek-chat
```

AgentScope 与 Spring AI 两个适配器都直接使用该 OpenAI 兼容模型；配置了 Key 即走真实模型，未配置则自动使用确定性模型。

### 3.2 Spring AI

```yaml
grokbot:
  agent.framework: spring-ai
  llm:
    provider: deepseek              # 两个框架可共用同一 DeepSeek 配置
    api-key: ${DEEPSEEK_API_KEY:}
    base-url: https://api.deepseek.com
    model: deepseek-chat
```

Spring AI 适配器使用 `ChatClient` 流式对话，工具以 `ToolCallback` 桥接到平台 `ToolInvoker`。无 `ChatModel` 时自动使用确定性实现，方便离线测试。

### 3.3 单任务指定框架

```bash
curl -X POST http://localhost:8080/v1/bots/$BOT_ID/tasks \
  -H 'Content-Type: application/json' \
  -d '{"goal":"Summarise the release notes","framework":"spring-ai"}'
```

`framework` 取值：`agentscope` | `spring-ai` | `deterministic`。

## 4. 持久化：内存 vs MongoDB

```yaml
grokbot:
  persistence.mode: memory   # 默认
  # persistence.mode: mongo
spring:
  mongodb:
    uri: mongodb://localhost:27017/grokbot
```

> 注意：Spring Boot 4 的 MongoDB 配置前缀是 `spring.mongodb.*`（不是 3.x 的 `spring.data.mongodb.*`）。

两种模式共用同一套 Repository 适配器与查询语义；集合清单见 [ARCHITECTURE.md](ARCHITECTURE.md#10-持久化与多租户)。Mongo 模式建议自建索引（示例）：

```javascript
db.agent_tasks.createIndex({userId:1, status:1, createdAt:-1});
db.agent_tasks.createIndex({status:1, leaseExpiresAt:1});
db.platform_events.createIndex({taskId:1, sequence:1}, {unique:true});
db.platform_events.createIndex({sequence:1});
db.chat_messages.createIndex({conversationId:1, createdAt:1});
db.bot_memories.createIndex({userId:1, botId:1, layer:1});
db.approvals.createIndex({userId:1, status:1});
db.routines.createIndex({enabled:1, nextTriggerAt:1});
```

## 5. 多 Pod：Redis 协调

```yaml
grokbot:
  coordination.mode: redis
spring:
  data.redis:
    host: localhost
    port: 6379
```

启用后：

- Redisson 分布式锁（Routine 调度、恢复扫描、队列消费互斥）。
- Redis Pub/Sub 事件总线（SSE 跨 Pod 实时推送）。
- Redis Streams 任务队列（可选，`grokbot.task.queue-enabled`）。
- 任务租约 + 心跳 + 启动恢复保证 Pod 崩溃后任务被重新接管。

## 6. Docker Compose（Mongo + Redis + 应用）

```bash
docker compose up --build
```

compose 默认使用 `persistence=mongo`、`coordination=redis`、`llm.provider=deepseek`。在宿主机 `export DEEPSEEK_API_KEY=sk-...` 后执行 `docker compose up`，compose 会把它透传给应用；没有 Key 时会自动降级为确定性模型。

## 7. 配置项总览

| 配置 | 默认值 | 说明 |
| --- | --- | --- |
| `grokbot.persistence.mode` | `memory` | `memory` / `mongo` |
| `grokbot.coordination.mode` | `memory` | `memory` / `redis` |
| `grokbot.agent.framework` | `agentscope` | `agentscope` / `spring-ai` / `deterministic` |
| `grokbot.agent.max-concurrent-runs` | `8` | 并行 Run 上限 |
| `grokbot.agent.run-timeout` | `10m` | Run 超时 |
| `grokbot.agent.max-iters` | `16` | ReAct 最大迭代 |
| `grokbot.agent.fallback-to-deterministic` | `true` | 框架不可用时降级 |
| `grokbot.llm.provider` | `deepseek` | `deepseek` / `spring-ai` / `deterministic` |
| `grokbot.llm.api-key` | 空 | 默认读 `DEEPSEEK_API_KEY` 环境变量 |
| `grokbot.llm.base-url` | `https://api.deepseek.com` | OpenAI 兼容端点 |
| `grokbot.llm.model` | `deepseek-chat` | 模型名 |
| `grokbot.llm.reasoning-effort` | `high` | 默认推理强度：`minimal` / `low` / `medium` / `high` / `max`；任务/聊天请求可用 `reasoningEffort` 覆盖 |
| `grokbot.task.queue-enabled` | `true` | 是否经队列 |
| `grokbot.task.poll-interval` | `500ms` | 队列轮询 |
| `grokbot.task.max-attempts` | `3` | 最大尝试次数 |
| `grokbot.task.retry-backoff` | `2s` | 退避基数 |
| `grokbot.task.lease-duration` | `2m` | 租约时长 |
| `grokbot.task.heartbeat-interval` | `20s` | 心跳间隔 |
| `grokbot.context.max-tokens` | `8000` | 上下文总 token 预算（当前请求除外）；超预算按 source→memory→attachment→artifact→recent 顺序压缩，summary/当前请求不丢 |
| `grokbot.context.recent-messages` | `24` | 原文保留的最近消息数 |
| `grokbot.context.summary-refresh-every-messages` | `8` | 滚动摘要触发阈值 |
| `grokbot.context.artifact-max-items` / `attachment-max-items` | `3` / `8` | 注入摘要的交付物/附件数量，其余仍列 id |
| `grokbot.memory.working.provider` | `auto` | `auto` / `memory` / `document`（mongo 模式自动持久化 L1） |
| `grokbot.memory.working.ttl` | `12h` | L1 过期时间 |
| `grokbot.memory.embedding.provider` | `auto` | `auto` / `hashing` / `spring-ai`（auto 优先真实 embedding） |
| `grokbot.memory.ranking.lexical-scan` | `200` | 关键词候选扫描条数（0 关闭） |
| `grokbot.memory.ranking.mmr-enabled` | `true` | 召回后 MMR 多样性重排 |
| `grokbot.memory.ranking.mmr-lambda` | `0.75` | 相关性/多样性平衡 |
| `grokbot.memory.ranking.dedupe-threshold` | `0.85` | 近似重复记忆阈值 |
| `grokbot.memory.merge.enabled` | `true` | 写入时模糊合并近似表述（L1/L4 除外） |
| `grokbot.memory.merge.threshold` | `0.9` | 模糊合并相似度阈值 |
| `grokbot.memory.merge.scan` | `200` | 模糊合并候选扫描条数 |
| `grokbot.memory.recall.cross-conversation-episodes` | `false` | 跨会话召回 L2 任务结果（默认关闭，避免不相关任务污染上下文） |
| `grokbot.memory.recall.cross-conversation-artifacts` | `false` | 跨会话召回 L4 交付物引用（默认关闭，需显式开启） |
| `grokbot.memory.extraction.stale-processing-timeout` | `10m` | 崩溃 worker 的 PROCESSING 任务回收阈值 |
| `grokbot.routine.enabled` | `true` | 调度开关 |
| `grokbot.routine.poll-interval` | `5s` | 到期扫描 |
| `grokbot.routine.webhook-secret` | 空 | Webhook 校验备选 secret |
| `grokbot.approval.auto-review` | `true` | Auto Review 开关 |
| `grokbot.deliverable.repair.enabled` | `true` | 校验失败 / 质量阻断时自动请求模型修复 |
| `grokbot.deliverable.repair.max-attempts` | `2` | 单次生成最多修复轮数 |
| `grokbot.deliverable.repair.polish-enabled` | `true` | 有效但质量分低于阈值时做一次润色 |
| `grokbot.deliverable.repair.polish-threshold` | `70` | 触发润色的质量分阈值（0–100） |
| `grokbot.deliverable.repair.max-source-chars` | `12000` | 修复提示中携带的原文上限 |
| `grokbot.deliverable.repair.timeout` | `90s` | 单次修复模型调用超时 |
| `grokbot.approval.ttl` | `30m` | 审批过期 |
| `grokbot.approval.grant-ttl` | `7d` | ALLOW_ALWAYS 授权 TTL |
| `grokbot.sandbox.root` | `${java.io.tmpdir}/grokbot-sandbox` | 沙箱根目录 |
| `grokbot.sandbox.command-timeout` | `60s` | 命令超时 |
| `grokbot.sandbox.max-output-bytes` | `262144` | 输出截断 |
| `grokbot.artifact.storage` | `local` | `local` / `s3` |
| `grokbot.artifact.public-base-url` | `http://localhost:8080` | 本地分享链接域名（公网部署改为真实域名） |
| `grokbot.artifact.share-mode` | `local` | 默认分享方式 `local` / `s3` |
| `grokbot.artifact.s3-public-base-url` | 空 | S3/KS3 公网访问前缀；为空时 s3 分享返回 400 |
| `grokbot.artifact.local-root` | `${java.io.tmpdir}/grokbot-artifacts` | 本地对象存储根 |
| `grokbot.artifact.endpoint/bucket/region/access-key/secret-key` | - | S3/KS3 |
| `grokbot.browser.provider` | `http` | `http` / `playwright` |
| `grokbot.skills.locations` | `classpath:skills`, `file:./skills` | 技能目录 |
| `grokbot.skills.install-dir` | `./skills` | 控制台/API 安装的技能写入目录 |
| `grokbot.tool.mcp.enabled` | `false` | 配置文件声明的 MCP 服务器总开关 |
| `grokbot.tool.mcp.user-install-enabled` | `true` | 允许控制台/API 安装第三方 MCP |
| `grokbot.tool.mcp.allow-stdio-install` | `false` | 允许 stdio MCP（会启动本地进程，谨慎开启） |
| `grokbot.tool.mcp.install-file` | `./data/mcp-servers.json` | 已安装 MCP 定义的持久化文件 |
| `grokbot.tool.custom.install-file` | `./data/custom-tools.json` | 自定义 HTTP 工具持久化文件 |
| `grokbot.security.api-token` | 空 | 可选 Bearer Token |
| `grokbot.security.default-user-id` | `demo-user` | 无租户头时默认用户 |

## 8. 可观测性与审计

- `GET /actuator/health`：存活/就绪。
- `GET /actuator/metrics`、`/actuator/prometheus`：Micrometer 指标。
- Tracing：`micrometer-tracing-bridge-otel` 已引入，`management.tracing.sampling.probability` 默认 0，生产按需开启。
- 审计：`platform_events` 持久化全量事件；`agent_runs` 保存每次执行；`approvals`/`approval_rules` 保存人工决策与授权；Tool 调用日志由 `ToolInvoker` 输出（含 toolId、tenant、taskId、幂等键、耗时、结果状态）。
- Token 用量：每次模型调用发布 `TOKEN_USAGE`（输入/输出/缓存命中/合计/命中率，含 `estimated` 标记）；`GET /v1/tasks/{taskId}/usage` 查任务明细，`GET /v1/usage/summary` 查进程汇总（按 source / model）。

### 8.1 第三方扩展

- MCP 服务器由控制台/API 安装后立即连接（支持 Streamable HTTP、SSE、stdio），工具进入 `/v1/tools`，仍受 PolicyEngine、审批与审计约束；
- 自定义 HTTP 工具的 URL / headers / body 支持 `{{argument}}` 模板，默认风险 `HIGH`，执行前同样经过审批；
- `stdio` MCP 等价于在宿主机执行第三方命令，默认关闭；仅限可信环境显式开启；
- 安装接口本身没有独立的管理员鉴权，公网部署前必须在其前面加认证/网关；
- 已安装 MCP 定义保存在 `grokbot.tool.mcp.install-file`（默认 `./data/mcp-servers.json`），技能保存在 `grokbot.skills.install-dir`（默认 `./skills`），重启后自动恢复。
- 知识库文档复用附件解析与对象存储；对话仅注入 token 预算内的片段，原文始终保留在对象存储。
- 交付物分享链接是**无鉴权的 token URL**，默认本地模式；公网部署请设置 `grokbot.artifact.public-base-url`，并按需启用对象存储公网访问或加网关限流。

## 9. 生产加固清单

1. 必须替换沙箱 Provider 为 Firecracker / 独立 Sandbox 集群；本地实现仅用于开发与低风险任务。
2. 配置 IAM/OAuth2、租户隔离与网络策略；不要把 `X-User-Id` 直接暴露给不可信入口。
3. 使用 MongoDB 副本集 + Redis 高可用；开启事件与任务集合的 TTL/归档策略。
4. 真实模型接入时启用 Auto Review + 审批；高风险工具（shell/browser/文件写）保持 `HIGH` 风险等级。
5. 开启 OTel 采样与集中日志；对任务失败率、审批等待时长、队列积压、租约超时建立告警。
6. 定期清理过期审批、幂等键、事件日志与沙箱实例。

## 10. 常见问题

| 现象 | 排查 |
| --- | --- |
| 任务一直 QUEUED | 检查 `grokbot.task.queue-enabled` 与队列 Worker 日志；memory 模式下 Worker 在应用内，确认没有异常 |
| 任务卡在 WAITING_APPROVAL | 调 `GET /v1/approvals` 查看待审批；Auto Review 可能升级为人工审批 |
| SSE 收不到事件 | 确认订阅的是任务创建之后的 taskId；断线后使用 `Last-Event-ID` 重新连接 |
| 启动报 Mongo 连接失败 | 默认 memory 模式不应连接 Mongo；若切了 mongo 模式请确认 URI 与网络 |
| 启动报 `Unresolved compilation problems` 或端口占用 | 先 `mvn clean package`（IDE 可能把带错误的 .class 写入 target），再确认 `lsof -i :8080` 后重启 |
| 想一键冒烟全部功能 | 服务启动后运行 `python3 scripts/verify-e2e.py http://127.0.0.1:8080` |
| 真实模型 401/404 | 检查 `DEEPSEEK_API_KEY` / `base-url` / `model` 是否正确（默认 `https://api.deepseek.com` + `deepseek-chat`） |
| 想看内置交付物 Bot | 打开 `http://localhost:8080/`（联调控制台），或 `GET /v1/builtin-bots` |
| 沙箱命令被拒绝 | 命令模式可能命中策略引擎危险规则；该行为是安全设计，不是 bug |
| 交付物没有自动修复 | 无 API Key 时 `deterministic` 模型不能修复；确认 `DEEPSEEK_API_KEY` 与 `grokbot.deliverable.repair.enabled`，并在 SSE 中查看 `DELIVERABLE_REPAIR_*` 事件 |
| 产物卡片显示「质量 60」 | 结构有效但内容偏薄；按提示补充章节/节点，或调高 `polish-threshold` 让平台自动润色 |