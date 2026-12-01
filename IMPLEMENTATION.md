# AutoBot 复刻平台 · 实现总览

本仓库将 [README](./README.md) 中的需求文档实现为一个可编译、可运行、可测试的 **Java 21 + Spring Boot 4.0.8 + WebFlux** 持久化多 Agent 平台。

> 需求文档要求 Agent 层 **至少适配 AgentScope Java 2.0.4 与 Spring AI 2.0.2 两套方案**，两者均已以真实框架 API 集成（非占位桩），并且共用同一套 `AgentRuntime` 业务抽象。

## 快速开始

```bash
# 需要 JDK 21 + Maven 3.9+
mvn test                        # 全部单元测试 + 集成测试（离线，无需外部服务）
mvn -DskipTests package
java -jar target/autobot-platform-1.0.0-SNAPSHOT.jar
curl http://localhost:8080/v1/system/info
```

默认模型为 **DeepSeek**（`deepseek-chat`），API Key 默认读取环境变量 `DEEPSEEK_API_KEY`；没有 Key 时自动降级为确定性模型，因此不依赖 MongoDB/Redis/API Key 也能完整演示。

```bash
export DEEPSEEK_API_KEY=sk-...     # 可选：配置后使用真实 DeepSeek 模型
mvn -DskipTests package && java -jar target/autobot-platform-1.0.0-SNAPSHOT.jar
```

启动后打开 **http://localhost:8080/**（或 `/console`）使用内置的联调 & 测试控制台。已使用真实 DeepSeek Key 完成端到端验证：AgentScope 与 Spring AI 两种 Runtime 均能真实调用模型，全部交付物格式生成成功，SSE 实时事件与自动 Artifact 落库均正常。

控制台还支持：网页修改 LLM 配置（缺省读取配置文件，保存即时生效）、未选择 Bot 时默认由大脑 Bot 拆解/派发/汇总，以及多 Bot 并行/串行协作。

![大脑 Bot 默认协调并汇总](docs/screenshots/console-brain-completed.png)

连续对话：在同一会话中继续发送消息，平台自动带上上一版交付物继续编辑：

![连续对话](docs/screenshots/console-chat-continuity.png)

交付物可直接在控制台编辑并保存为新版本（同一 artifactId，版本号递增）：

![编辑交付物](docs/screenshots/console-artifact-edit.png)

AI 对话编辑交付物（同一产物 ID，版本递增）：

![AI 编辑交付物](docs/screenshots/console-ai-edit.png)

Mermaid Bot 生成并由控制台本地渲染的登录时序图：

![Mermaid 本地渲染](docs/screenshots/console-mermaid-preview.png)

Open Design Bot 生成、AI 修改后由控制台本地 SVG 渲染的 UI 设计稿：

![Open Design 本地渲染](docs/screenshots/console-open-design-preview.png)

SVG Bot 生成、AI 修改后由控制台本地渲染：

draw.io 通用图表（AI 生成 BPMN，任意 draw.io 类型均可）：

![draw.io BPMN](docs/screenshots/console-drawio-bpmn-preview.png)

![draw.io UML 类图](docs/screenshots/console-drawio-uml-preview.png)

![draw.io ER 图](docs/screenshots/console-drawio-er-preview.png)

![SVG 本地渲染](docs/screenshots/console-svg-preview.png)

控制台面板折叠（多 Bot 协作、LLM 配置默认收起）：

![控制台折叠面板](docs/screenshots/console-collapsed-panels.png)

任务请求过程中的暂停 / 继续 / 取消：

![任务暂停与继续](docs/screenshots/console-task-pause-resume.png)

系统架构图 Bot 生成的分层架构图（本地 SVG 预览）：

![系统架构图预览](docs/screenshots/console-architecture-preview.png)

SVG 信息图、Excalidraw 白板与 Open Design 设计稿（内容丰富度升级后）：

![SVG 信息图](docs/screenshots/console-svg-rich.png)

![Excalidraw 白板](docs/screenshots/console-excalidraw-rich.png)

![Open Design 设计稿](docs/screenshots/console-open-design-rich.png)

Markdown 一键转 draw.io 脑图：

![Markdown 转脑图](docs/screenshots/console-conversion-mindmap.png)

HTML 一键转 Open Design 设计稿：

![HTML 转 Open Design](docs/screenshots/console-conversion-open-design.png)

定时任务模块：

![定时任务](docs/screenshots/console-scheduled-tasks.png)

会话内全部产物打包下载：

![会话产物打包下载](docs/screenshots/console-chat-archive.png)

DeepSeek 全家桶应用 API 能力中心：

![DeepSeek 应用 API](docs/screenshots/console-deepseek-capabilities.png)

对话首轮启用联网搜索 / 阅读链接 / 安全审核：

![DeepSeek 对话开关](docs/screenshots/console-deepseek-chat-options.png)

「查询最近 AI 热点新闻」自动联网修复后的真实报告：

![AI 热点新闻自动联网修复](docs/screenshots/console-ai-news-fixed.png)

AI 对话附件上传与解析：

![附件上传与解析](docs/screenshots/console-attachments.png)

附件内容进入连续对话上下文：

![附件上下文对话](docs/screenshots/console-attachment-chat.png)

`.pos` 时序图附件自动转换为 draw.io（本地 SVG 预览）：

![POS 时序图转 draw.io](docs/screenshots/console-pos-sequence-drawio.png)

`.pos` 思维导图附件自动转换为 Markdown 大纲：

![POS 思维导图转 Markdown](docs/screenshots/console-pos-travel-markdown.png)

draw.io 交付物本地 SVG 预览（无需 draw.io Viewer）：

![draw.io 本地预览](docs/screenshots/console-drawio-preview.png)

Excalidraw 交付物本地 SVG 预览（无需外部库）：

![Excalidraw 本地预览](docs/screenshots/console-excalidraw-preview.png)

![AutoBot 联调 & 测试控制台（真实 DeepSeek 服务）](docs/screenshots/console-live-deepseek.png)

未选择 Bot 时按输入自动路由（默认「自动选择」）：

![自动选择 Bot 与交付格式](docs/screenshots/console-auto-routing.png)

多 Bot 并行/串行协作，完成后自动汇总生成最终交付物：

![多 Bot 并行执行与汇总](docs/screenshots/console-ensemble-completed.png)

真实 DeepSeek 生成并自动落库的 HTML 交付物示例：

![DeepSeek 生成的 HTML 交付物](docs/screenshots/real-html-deliverable.png)

## 文档索引

| 文档 | 内容 |
| --- | --- |
| [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md) | 六大子系统实现、模块边界、执行链路、双 Agent 框架适配、状态机 |
| [docs/API.md](docs/API.md) | REST + SSE 接口、请求示例、错误码、断线续传 |
| [docs/OPERATIONS.md](docs/OPERATIONS.md) | 启动、配置项、Mongo/Redis/Docker、切换 Agent 框架、生产加固 |
| [docs/AGENT-RUNTIME.md](docs/AGENT-RUNTIME.md) | AgentScope 2.0.4 / Spring AI 2.0.2 适配细节、事件映射、扩展新框架 |
| [docs/MINDMAP.md](docs/MINDMAP.md) | 思维导图 Bot、XMind 风格 JSON 结构、Markdown ↔ 脑图 / PPT 互转 |
| [docs/ARCHITECTURE-BOT.md](docs/ARCHITECTURE-BOT.md) | 系统架构图 Bot、C4/分层 JSON、SVG/draw.io 导出与 MCP/技能集成 |
| [docs/PPTX-DESIGN.md](docs/PPTX-DESIGN.md) | PPT 模板、主题、图标、封面配图、MCP/技能图片交接 |

## 已实现能力（对应 README 六个子系统）

- **推理强度可选**：任务提交（`reasoningEffort`）与聊天消息都支持 `minimal/low/medium/high/max`，默认 `high`（`grokbot.llm.reasoning-effort`）；AgentScope 通过 `GenerateOptions.reasoningEffort` 下发，Spring AI 通过 `DeepSeekChatOptions` 下发，DeepSeek 将低于 `max` 的级别归一化为 `high`，非法值返回 400，`/v1/system/info` 暴露当前默认值。
- **Agent Orchestration**：Brain + Worker、动态委派、AgentMessage 协作协议、AgentScope ReAct 与 Spring AI ChatClient 双适配；父任务完成时通过 `ChildResultAggregator` 做结构化/LLM 汇总，而不是简单拼接子任务摘要。
- **Memory / Context Engineering**：统一的 `AgentContextAssembler` 按 token 预算组装「滚动摘要 + 固定约束 + 最近对话 + 上一版交付物 + 本会话附件 + 长期记忆 + 实时来源」，所有 Agent Runtime 共用同一上下文块；L1 Working 在每轮对话写入并在主链召回，L2/L3 异步提取（不阻塞 SSE），L4 交付物记忆随 Artifact 创建/升版登记；向量检索（内存/Milvus REST，provider=auto 时优先 Spring AI 多语言 embedding）与中文 n-gram 关键词回退，MMR 多样性与同内容合并避免重复记忆；提供列表/详情/删除/固定记忆管理 API；上下文 token/召回指标写入 AgentRun.usage。
- **记忆管理 & 上下文调试**：控制台新增「记忆」页，可按 Bot 浏览 L1~L4 记忆、固定/取消固定、删除单条（同步清理向量与 L1）；`GET /v1/tasks/{taskId}/context` 可预览下一次运行将收到的完整上下文与 token 指标。
- **Computer / Sandbox**：统一 SandboxRuntime，本地 Provider（路径 jail、超时强杀、状态机），BrowserRuntime（HTTP 抓取 + Playwright）。
- **内置交付物 Bot**：HTML / Markdown / **思维导图** / **系统架构图** / draw.io / Excalidraw / **Mermaid** / **Open Design** / **SVG** / **PowerPoint (PPTX)** 十个内置 Bot，任务完成自动生成并持久化对应格式 Artifact；PPTX Bot 参考 Gamma 的卡片式叙事，输出封面、议程、章节页与讲者备注；支持同步 `POST /v1/deliverables`。
- **PPTX 数据页（原生表格）**：幻灯片 Markdown 中的表格（表头 + 分隔行 + 数据行，最多 6 列 × 6 行）会渲染为原生、可编辑的 PowerPoint 表格（主题表头 + 隔行底色），并写入 outline 与 slide metadata（`table.columns` / `table.rows`），补齐数据与对比页；非表格页保持原有卡片式版式。
- **PPTX 设计系统**：5 种模板（aurora/executive/tech/editorial/creative）× 7 套主题（violet/ocean/forest/sunset/corporate/rose/mono），支持自定义强调色；按标题自动匹配图标（Java2D 生成 PNG，无需字体/emoji），封面/结束页生成模板化抽象插画；支持 Markdown 设计头、请求 metadata 和异步会话 message metadata 透传；`pptAssets` 接受外部 MCP/技能提供的 base64 PNG/JPEG，渲染器不访问网络；控制台新增模板/主题/图标/插画选择与主题化预览。
- **思维导图 Bot（XMind 风格）**：输出 `.mindmap.json`，支持中心主题、多级分支、备注（note）、标签（labels）、标记（markers：priority/star/flag/question）、折叠状态、跨主题关联线与主题色板；控制台本地 SVG 渲染左右平衡脑图；兼容 XMind 导出的 `content.json`（`rootTopic` 结构）；Markdown 大纲可按标题层级/列表缩进无损转成脑图，反向可还原为 Markdown。
- **系统架构图 Bot**：输出可编辑的 `.architecture.json`（C4/分层：groups/nodes/edges，kind 语义色、5 套主题、自动列/行布局 + 重心排序、manual 坐标）；控制台本地 SVG 预览，支持 JSON 手动编辑、AI 对话编辑、导出可继续编辑的 draw.io 与独立 SVG；参考 C4、Structurizr、D2、PlantUML、draw.io、Excalidraw 等开源能力，并预留 MCP/技能集成点。
- **交付物质检与自动修复**：新增 `DeliverableQualityChecker`（10 种格式的密度/结构/连接性规则，0–100 分）与 `DeliverableRepairService`：生成后先做结构校验与质量评分，失败或阻断项带着行号与修复提示回喂模型，最多重渲染 2 轮（`grokbot.deliverable.repair.*` 可调）；成功/失败分别发出 `DELIVERABLE_REPAIR_STARTED` / `DELIVERABLE_REPAIRED` / `DELIVERABLE_REPAIR_FAILED`，产物 metadata 记录 `qualityScore` / `qualityFindings` / `repairAttempts`，控制台产物卡片显示质量分与修复轮数。Mermaid 校验从「首行关键词」升级为按图类型的逐行语法检查（未闭合 subgraph/loop、未加引号的括号标签、缺冒号消息、空 gantt/pie、悬空 ER 关系等）。
- **Token 用量事件与统计**：新增 `TokenUsage`（统一 DeepSeek / Spring AI / AgentScope 的 usage 字段）与 `TokenUsageRecorder`；每次模型调用发布 `TOKEN_USAGE` 事件，包含输入、输出、缓存命中、缓存写入、推理、合计与命中率（`cacheHitRate` / `cacheHitPercent`），带 `provider/model/source/taskId/runId/agentId` 作用域与 `estimated` 标记；AgentScope 从 `ModelCallEndEvent.getUsage()` 取数，Spring AI 从 `ChatResponse.metadata.usage`（含 DeepSeek 原生缓存字段）取数，确定性模型按字符估算并标记；Run 的 usage 合并 token 明细，新增 `GET /v1/tasks/{taskId}/usage` 与 `GET /v1/usage/summary`，控制台 SSE 面板把用量渲染为「输入 / 输出 / 缓存 (命中率) / 合计」。
- **全局事件模型升级**：新增 `TASK_DISPATCHED`、`TASK_STATUS_CHANGED`、`RUN_STEP_STARTED/COMPLETED/FAILED`、`AGENT_PLANNED`、`AGENT_REASONING`、`AGENT_TEXT`、`AGENT_MESSAGE`、`TOOL_FAILED`、`SKILL_STARTED/COMPLETED/FAILED`、`DELIVERABLE_GENERATING/VALIDATING/VALIDATED/VALIDATION_FAILED`、`ARTIFACT_VERSION_CREATED` 等类型；任务派发/状态、Agent 规划/推理/文本、工具与 Skill、交付物校验均有独立事件，控制台按 task/agent/tool/approval/artifact 分类着色，SSE 客户端可完整还原中间过程。
- **内容与视觉质量增强**：新增 `RichContentPlanner`，按 AI/旅行/电商/市场/平台等领域生成 7–9 个章节、每章 3–5 条要点的确定性内容；PPT 直出 11 页，系统架构图默认 6 区域 / 26 节点 / 35 连线，思维导图 36 个主题，Excalidraw 70+ 元素，Open Design 58 个元素，SVG 信息图 6 卡 + KPI + 行动条；Excalidraw/Open Design/SVG/架构/PPT/Mindmap 的 prompt 与技能同步提高内容密度和视觉规范。
- **AI 热点新闻自动联网修复**：新闻/热点/最新类请求自动启用 DeepSeek 联网搜索 + 网页抓取，注入「实时资料获取成功」上下文与来源；`http.fetch` 白名单补充主流 AI 新闻源；同步交付物直接生成带来源的真实新闻摘要，不再输出「未能获取实时数据」。
- **DeepSeek 全家桶应用 API**：接入 Search / Fetch / Files / OCR / ASR / TTS / safety_check；控制台「DeepSeek 能力」页可联网搜索、阅读链接、内容安全审核、语音识别/合成、OCR 与文件上传；对话支持「联网搜索 / 阅读链接 / 安全审核」开关，由服务端注入引用资料后再执行 Bot。
- **定时任务模块**：控制台新增「定时任务」页，支持 CRON / 固定间隔定时、选择执行 Bot、填写提示词、启用/暂停、立即执行、删除；后端复用 Routine 引擎，`input.prompt` 直接作为任务目标。
- **会话产物打包下载**：连续对话面板提供「打包下载产物 (N)」，将整段会话所有 Artifact 打包为 ZIP（含 manifest.json），一次下载全部交付物。
- **本地格式互转**：Markdown ↔ 思维导图、Markdown ↔ PowerPoint（.pptx 真实渲染与回读）、思维导图 → draw.io/Excalidraw、系统架构图 → draw.io/SVG、Mermaid → draw.io/Excalidraw、HTML → Open Design；全部在本地解析/生成，无需 LLM；控制台预览内「格式转换」可选择目标格式并生成新交付物；PPTX 转换会记录 `slideCount/slides/outline` 元数据。
- **draw.io 通用图表**：draw.io Bot 已从“架构图”扩展为任意 draw.io 图表（流程/BPMN/UML/ER/网络/组织架构/泳道/线框图等）；路由、技能、本地预览与 AI 修改均按通用图表处理。
- **SVG Bot**：AI 生成 `.svg` 矢量图 → 控制台本地渲染 → 直接编辑源码或 AI 对话修改；支持 `<title>` 提取、标准 SVG 元素与安全预览（剥离脚本/事件/foreignObject）。
- **请求暂停 / 继续 / 取消**：任务运行时支持 `pause`（中断当前 Run、状态置 PAUSED）、`resume`（QUEUED 重新派发、任务 ID/上下文保留）、`cancel`（终止任务）；控制台任务表、任务详情、SSE 面板均提供暂停/继续/取消按钮，并显示「已暂停」状态。
- **控制台折叠卡片**：所有带标题的面板增加「收起/展开」；「多 Bot 协作」与「大模型（LLM）配置」默认折叠，页面首屏更紧凑。
- **Mermaid / Open Design AI 工作流**：两个新 Bot 均支持 AI 生成 → 本地渲染 → 手动编辑 → AI 对话修改；Mermaid 在控制台本地渲染流程图/时序图，Open Design 在控制台本地 SVG 渲染 canvas/elements 设计稿。
- **大脑 Bot（默认协调）**：未选择具体 Bot 时，大脑 Bot 使用 LLM 拆解任务、选择并派发多个交付物 Bot（并行/串行）、汇总生成最终交付物；离线自动回退确定性计划。
- **POS 图示解析**：上传 `.pos` 自动识别 **UML 时序图** 与 **思维导图**，本地转换为对应交付物：时序图 → draw.io（参与者/生命线/消息），思维导图 → Markdown 完整大纲；控制台支持「自动（按附件类型）」转换。
- **附件上传与解析**：AI 对话支持上传文本/Markdown/CSV/JSON/HTML/DOCX/XLSX/PPTX/PDF/图片，服务端本地解析后自动注入任务上下文；支持一键将附件转换为 Markdown/HTML/draw.io/Excalidraw 交付物，图片会内嵌到交付物中。
- **AI 对话编辑交付物**：在任意交付物预览弹窗中打开「AI 编辑」，用自然语言指令迭代修改；平台提交编辑任务，完成后把结果保存为同一 artifactId 的新版本（自动跳过重复产物监听），支持连续多轮指令。
- **本地预览/编辑 & MCP 工具**：内置 `deliverable.preview`、`deliverable.edit` 两个进程内 MCP 风格工具，支持全部文本交付物的本地校验、结构预览、文本编辑与新版本保存；安装编辑技能（HTML/Markdown/draw.io/Excalidraw 等）。控制台对思维导图、draw.io、Excalidraw、Mermaid、Open Design、SVG 提供无外部依赖的本地渲染。
- **连续对话 & 交付物编辑**：同一会话可多轮继续；任务上下文只保存最近消息引用、本会话附件 id 和历史交付物 id，执行时由 `AgentContextAssembler` 加载并做「结构摘要 + 头尾摘录 + artifactId 引用」，因此多轮之后附件/交付物不会因为固定 12 条消息或 12k 字符截断而丢失；会话消息 metadata 与 conversation metadata 双重保存附件 ID，超过最近消息窗口的附件仍会进入上下文；滚动摘要与 pinnedFacts 保留早期硬约束；Bot 始终能在上一版基础上修改；控制台提供消息线程与「发送并继续」，并支持在预览弹窗中直接编辑正文并保存为同一产物的新版本。
- **网页 LLM 配置**：控制台可修改 Provider/Base URL/模型/API Key/Temperature/Max Tokens，默认读取配置文件，保存后动态生效且 Key 只显示掩码。
- **多 Bot 协作汇总**：同一任务并行或串行交给多个 Bot，平台等待全部完成后调用 DeepSeek 汇总（离线确定性回退），最终生成 Markdown/HTML/draw.io/Excalidraw 交付物；控制台支持多选 Bot、执行方式与实时进度。
- **智能 Bot 路由**：显式格式/显式 Bot 优先；单 Bot 自动生成时按关键词 + LLM 分类选择最合适的交付物 Bot（控制台默认改由大脑 Bot 协调）。
- **DeepSeek 风格控制台**：单列对话布局（欢迎页 / 建议提示词 / 用户气泡 / Markdown 助手消息 / 圆角输入卡），高级面板收进「调试面板」侧边抽屉；推理强度、PPT 选项、附件、联网开关集中在输入卡内，移动端单列适配。
- **联调 & 测试控制台**：零依赖离线单页（`/` 与 `/console`），Bot 下拉默认「自动选择」，支持 SSE 实时事件、四格式预览下载、审批中心、记忆管理（浏览/固定/删除）与系统信息。
- **自定义 HTTP 工具**：新增 `CustomToolService` / `CustomHttpToolExecutor` / JSON 持久化；URL、headers、body 支持 `{{argument}}` 模板，注册为 `category=CUSTOM` 工具（默认 HIGH 风险），调用复用策略/审批/幂等/审计；提供 `/v1/tools/custom` 增删改查与启停。
- **会话历史与分享**：新增 `GET /v1/chats` 全局会话列表与 `ConversationShareService`；侧栏「最近会话」可回看历史消息，聊天头部一键生成 `/share/chat/{token}` 只读 HTML（转义 + CSP + 可撤销）。新增「历史会话」一级页面：分页拉取 `/v1/chats`，并合并 `/v1/brain/runs` 的大脑任务（按 updatedAt 排序、显示协调状态、可打开大脑协调详情），按会话 ID / 标题过滤、复制完整 ID；输入 `conv_...` 或访问 `?conversationId=conv_xxx` 可直接打开指定会话，聊天头部同步展示并支持复制完整会话 ID。
- **会话级 SSE 订阅**：新增 `GET /v1/chats/{conversationId}/events` 与 `ConversationEventService`：按会话查询全部任务（GROUP 多 Bot、大脑子任务），先按全局 sequence 回放每个任务的历史事件，再接入 `PlatformEventService.streamUser` 实时流并按 task→conversation 缓存过滤；控制台「会话 SSE」页面支持按 Bot 过滤、Bot 颜色标识、连续文本增量合并、Last-Event-ID 断线续传。同时修正 `InMemoryDocumentStore` 数值字段排序（sequence/createdAt）按数值而非字符串比较。
- **消耗统计**：`TokenUsageRecorder` 增加租户级累计（`byUser`）和按来源/模型/Bot/任务/天等维度聚合，保留每用户最近 300 次调用；新增 `GET /v1/usage/overview` 返回累计 totals、缓存指标、`byModel/bySource/byBot/byTask/byDay/recent`、平均值和估算占比。控制台新增「消耗统计」页面：10 个汇总卡片、按模型/来源/Bot/任务分组表、每日趋势和最近 100 次调用明细，支持刷新并随用户切换隔离数据。
- **控制台信息架构**：定时任务、Bot 专家、技能与工具、DeepSeek 能力从调试抽屉提升为一级导航；调度、扩展、系统、审批仍保留在调试面板。左侧导航改为固定定位（内容区 `margin-left` 让位），页面滚动时导航始终可见，窄屏（≤900px）自动隐藏并恢复内容区全宽。
- **扩展创建弹框**：技能与工具页顶部提供新建 MCP / 技能 / 自定义工具入口，统一弹框表单调用既有安装 API，提交后刷新列表。
- **会话历史修复**：大脑 Bot 任务不再只存在于调试抽屉，而是以 🧠 条目进入「最近会话」；普通会话与大脑任务列表分开容错，避免单个接口失败导致整列为空。
- **Google / OpenAI 风格主题**：浅灰侧栏 + 白色工作区 + 黑色主按钮 + 轻边框卡片；导航改为纯文字，减少高饱和渐变与深色噪音。
- **定时任务面板重构**：新建表单从页面内联改为默认收起 + 弹框；列表卡片提供编辑/执行/暂停/删除，新增 `PUT /v1/routines/{id}` 与更新后重新调度。
- **知识库**：新增 `KnowledgeBaseService` + `/v1/knowledge-bases`（创建/删除/文档上传/列表）；文档复用附件解析与对象存储，聊天与大脑 Bot 都支持 `knowledgeBaseId`，文档作为附件进入统一上下文装配。
- **交付物在线分享**：新增 `ArtifactShareService`，支持 `local`（`/share/{token}` 本地 token URL，默认）与 `s3`（对象存储公网 URL），提供创建/列出/撤销接口，公开响应带 sandbox CSP。
- **第三方 MCP / 技能安装**：新增 `McpServerService`（JSON 持久化 + 运行时安装/同步/删除，支持 Streamable HTTP / SSE，stdio 需显式开启）与 `SkillInstallService`（校验 Markdown + YAML、写入受管目录、即时注册、可删除）；新增 `/v1/mcp/servers`、`/v1/skills/install`、`/v1/skills/installed`、`DELETE /v1/skills/{id}`；工具仍复用策略/审批/审计，技能重启后由加载器恢复。
- **Tool / Skill Runtime**：Markdown+YAML Skill 加载/注册/渲染 + Teach by Demonstration 技能草稿；Tool Registry + Invoker + 策略/审批/幂等/审批恢复桥接；内置 shell/fs/http/memory/task/browser/artifact/skill 工具；MCP 工具同步。
- **Routine Engine**：CRON / INTERVAL / WEBHOOK / EVENT，持久化调度、幂等、分布式锁、执行记录。
- **Security / Approval**：代码级 PolicyEngine、Auto Review、HITL 审批、作用域 ALWAYS 授权（工具+参数/路径+TTL）。

此外：

- **Task Runtime**：CAS 抢占、队列、并行、租约/心跳、重试退避、检查点恢复、父子任务、取消传播。
- **SSE**：持久化事件日志 + 实时总线，`Last-Event-ID` 断线续传，历史与实时事件按 sequence 去重。
- **Artifact**：元数据 + 版本 + 校验和，本地对象存储 / S3 兼容 KS3。
- **持久化**：统一 `DocumentStore`（内存 / MongoDB Reactive），20 个集合，Repository 层强制租户隔离。
- **工程化**：REST/SSE API、RFC7807 错误、Actuator/Micrometer/OTel、Docker Compose、单元 + 端到端测试。

## 目录结构

```
src/main/java/com/example/grokbot/
├── bot/ chat/                  # 平台层
├── agent/                      # Agent Runtime / Factory / Orchestrator / Collaboration
├── task/                       # Task Runtime
├── context/                    # 上下文装配、滚动摘要、L1 工作记忆写入
├── memory/ skill/ tool/        # 认知与能力层
├── routine/ approval/ sandbox/ artifact/   # 执行与安全层
├── event/                      # 事件 + SSE
├── infrastructure/             # 配置、DocumentStore、协调、模型网关
├── interfaces/http/            # REST / SSE / DTO / 异常 / 租户
└── common/                     # 枚举、错误、工具
```

## 测试

```bash
mvn test
```

包含：

- 各模块单元测试（状态机、CAS、策略、Cron、Sandbox 越权、Skill 解析、Tool 幂等、记忆召回、事件回放等）。
- `MindMapCodecTest`：Markdown ↔ 思维导图树双向转换、XMind `content.json` 导入、标记/标签/关联线与 draw.io/Excalidraw 渲染。
- `PptxMarkdownReaderTest`：Markdown → PPTX → Markdown 往返，校验标题、要点与讲者备注。
- `ApiIntegrationTest`：真实 Spring 上下文下跑通 Bot → Task → SSE → Chat → Sandbox → Artifact → Skill → Memory。
- `DeliverableIntegrationTest`：十个内置 Bot、全部格式生成、Markdown ↔ 思维导图 / PPT 互转、系统架构图生成与 draw.io/SVG 转换 API、附件转换与多 Bot 汇总。
- `MultiFrameworkTaskTest`：同一任务分别由 `agentscope`、`spring-ai`、`deterministic` 三种 Runtime 执行。
- `MermaidSyntaxCheckerTest`：流程图/时序图/类图/状态图/ER/甘特/饼图的合法与非法样例，校验未闭合块、无引号括号、缺冒号消息、空图等判定。
- `DeliverableQualityCheckerTest`：10 种格式的密度与连接性规则、评分计算与严重级别。
- `DeliverableRepairServiceTest` / `DefaultDeliverableServiceRepairTest`：修复提示构造、输出清洗、无可用模型降级、修复成功落库与修复轮数上限。
- `TokenUsageTest` / `TokenUsageRecorderTest`：DeepSeek 缓存字段、Spring AI / AgentScope usage 归一化、合计推导、命中率计算、事件载荷与按任务/来源/模型聚合。
- `TaskDispatchServiceImplTest` / 两个 Runtime 测试：模型用量事件进入 SSE、合并进 Run usage，AgentScope 与 Spring AI 均能上报。
- `ReasoningEffortTest` / `ModelConfigurationTest` / `ApiIntegrationTest`：推理强度取值、默认与别名、DeepSeek 归一化、Spring AI options 下发，以及任务请求接受 `max`、拒绝非法值。
- `McpServerServiceTest` / `SkillInstallServiceTest`：MCP 安装校验（名称重复、URL、stdio 开关）、连接失败记录、卸载清理；技能文件落盘、列出、删除与非法文档拒绝。
- `CustomToolServiceTest` / `CustomHttpToolExecutorTest`：自定义工具注册/启停/删除、名称与 URL 校验，以及 URL/header/body 占位符渲染与真实 HTTP 调用。
- `KnowledgeBaseServiceTest` / `ArtifactShareServiceTest`：知识库创建、文档链接、按附件注入与删除；本地分享 URL、S3 配置校验与非法模式拒绝。
- `ConversationShareServiceTest`：会话分享 URL、HTML 转义与 CSP 页面、撤销。
- 控制台端到端：历史列表（普通会话 + 大脑任务）、DeepSeek 一级页、扩展弹框创建自定义工具均已通过浏览器实测。

## 与需求文档的边界说明

- 产品架构与能力按照 README 的公开资料推导实现，不冒充 xAI 内部源码。
- Spring Boot 版本采用 4.0.8（Spring AI 2.0.2 / AgentScope 2.0.4 的基线为 Spring Boot 4.0.x），而非需求文档写作时建议的 3.5.x。
- 本地 Sandbox 不等价于 Firecracker microVM；接口已按 Provider 模式设计，可替换为集群化实现。
- Milvus、KS3、Playwright、MCP 为可选适配器/扩展点，默认本地/内存实现保证平台可运行；生产替换方式见 [docs/OPERATIONS.md](docs/OPERATIONS.md)。