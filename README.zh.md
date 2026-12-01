# AutoBot · 持久化多 Agent 平台

<p align="center">
  <img alt="Java" src="https://img.shields.io/badge/Java-21-ED8B00?logo=openjdk&logoColor=white">
  <img alt="Spring Boot" src="https://img.shields.io/badge/Spring%20Boot-4.0.8-6DB33F?logo=springboot&logoColor=white">
  <img alt="WebFlux" src="https://img.shields.io/badge/WebFlux-Reactive-6DB33F">
  <img alt="AgentScope" src="https://img.shields.io/badge/AgentScope-2.0.4-4B32C3">
  <img alt="Spring AI" src="https://img.shields.io/badge/Spring%20AI-2.0.2-6DB33F">
  <img alt="License" src="https://img.shields.io/badge/License-Apache--2.0-blue">
</p>

> 输入一句话，得到一份**可以直接使用的交付物**：HTML、Markdown、思维导图、系统架构图、draw.io、Excalidraw、Mermaid、SVG、UI 设计稿或 PPTX —— 并且整个过程可观测、可中断、可追责、可版本迭代。

AutoBot 是一个用 **Java 21 + Spring Boot 4 + WebFlux** 实现的持久化多 Agent 平台。它把「Bot = 身份 + 记忆 + 运行时 + 工具 + 技能 + 定时任务 + 会话 + 交付物」当作一等公民，而不是把 Agent 塞进一次性的聊天请求里。

平台默认开箱即用：不配置数据库、不配置 API Key、不联网，也能完整跑通「提交任务 → Agent 执行 → SSE 事件流 → 交付物落库 → 预览 / 编辑 / 版本 / 格式互转」的全链路；配置 `DEEPSEEK_API_KEY` 后即切换为真实大模型。

> 文档导航：本文件面向**使用者**（上手、配置、集成）；产品架构与需求研究见 [README.md](README.md)，实现对照见 [IMPLEMENTATION.md](IMPLEMENTATION.md)。

![AutoBot 控制台](docs/screenshots/console-workbuddy-home.png)

对话进行中（左侧会话/知识库侧栏 + Markdown 气泡 + 底部输入卡）：

![AutoBot 对话式控制台](docs/screenshots/console-workbuddy-chat.png)

知识库管理与交付物在线分享：

![知识库](docs/screenshots/console-knowledge-base.png)

![交付物转在线](docs/screenshots/console-artifact-share.png)

定时任务、Bot 专家、技能与工具、DeepSeek 能力已提升为控制台一级页面：

![定时任务](docs/screenshots/console-routines.png)

![Bot 专家](docs/screenshots/console-bot-experts.png)

![技能与工具](docs/screenshots/console-catalog.png)

![新建定时任务](docs/screenshots/console-routine-modal.png)

![新建扩展](docs/screenshots/console-new-extension.png)

按会话 ID / 标题检索并分页查看全部历史会话：

![历史会话](docs/screenshots/console-history.png)

按会话 ID 订阅 SSE，实时归并多 Bot 事件（文本增量自动合并、可按 Bot 过滤）：

![会话 SSE](docs/screenshots/console-conversation-sse.png)

消耗统计：累计 Token、缓存命中、模型 / 来源 / Bot / 任务分组、每日趋势与最近调用明细：

![消耗统计](docs/screenshots/console-usage.png)

DeepSeek 能力（联网搜索、网页阅读、安全审核、语音/OCR）不再藏在调试抽屉：

![DeepSeek 能力](docs/screenshots/console-deepseek.png)

---

## 目录

- [为什么值得一读](#为什么值得一读)
- [核心特性](#核心特性)
- [内置交付物 Bot](#内置交付物-bot)
- [系统架构](#系统架构)
- [快速开始](#快速开始)
- [五分钟上手](#五分钟上手)
- [双 Agent 框架适配](#双-agent-框架适配)
- [配置说明](#配置说明)
- [能力详解](#能力详解)
- [API 概览](#api-概览)
- [测试与质量](#测试与质量)
- [部署](#部署)
- [项目结构](#项目结构)
- [扩展指南](#扩展指南)
- [文档索引](#文档索引)
- [常见问题](#常见问题)
- [已知限制与路线图](#已知限制与路线图)
- [贡献指南](#贡献指南)
- [许可证与致谢](#许可证与致谢)

---

## 为什么值得一读

市面上的「Agent 框架 Demo」通常止步于三个问题：**跑完就丢、过程不可见、产物没法用**。AutoBot 针对性地把这三件事做完整：

| 常见 Demo | AutoBot |
| --- | --- |
| 对话结束上下文就丢 | 四层记忆（L1 工作 / L2 情景 / L3 语义 / L4 交付物）+ 滚动摘要 + token 预算装配 |
| 任务黑盒，失败只能重跑 | 全量事件日志 + SSE 实时流 + `Last-Event-ID` 断线续传 + 暂停 / 继续 / 取消 / 重试 |
| 输出一段 Markdown 文本就结束 | 10 个交付物 Bot，任务完成自动校验并落库为带版本、校验和的 Artifact |
| Agent 框架二选一，换框架等于重写 | `AgentRuntime` 抽象，AgentScope 2.0.4 与 Spring AI 2.0.2 双真实适配，可逐任务切换 |
| 工具直接执行，没有边界 | 代码级 PolicyEngine + 自动审查 + HITL 审批 + 作用域授权（工具 / 参数 / 路径 / TTL） |
| 只能单机单实例 | 内存 / MongoDB 双持久化，内存 / Redis 双协调，租约 + 心跳 + 崩溃恢复 |

代码规模约 **4 万行 Java、428 个源文件、73 个测试类**，全部可编译、可运行、可测试。

---

## 核心特性

### Agent 运行时
- **Brain + Worker 双层编排**：未指定 Bot 时由大脑 Bot 拆解任务、选择并派发多个交付物 Bot（并行 / 串行），完成后做**结构化 / LLM 汇总**，而不是拼接子任务摘要。
- **双框架真实适配**：`agentscope`（ReAct 循环、原生事件翻译）、`spring-ai`（`ChatClient` 流式、`ToolCallback` 桥接）、`deterministic`（离线确定性）三种 Runtime 共用同一套业务抽象，可按任务字段或全局配置切换。
- **Agent 协作协议**：`AgentMessage` 类型化消息、父子任务、取消传播、`ChildResultAggregator` 结果聚合。

### 上下文与记忆
- **统一上下文装配** `AgentContextAssembler`：按 token 预算组装「滚动摘要 + 固定约束 + 最近对话 + 上一版交付物 + 本会话附件 + 长期记忆 + 实时来源」。
- **四层记忆**：L1 工作记忆（每轮写入、主链召回）、L2 情景、L3 语义、L4 交付物引用；L2/L3 异步提取，不阻塞 SSE。
- **召回质量**：向量检索（内存 / Milvus REST / Spring AI 多语言 embedding）+ 中文 n-gram 关键词回退，MMR 多样性重排、近似去重、写入时模糊合并。
- **上下文调试**：`GET /v1/tasks/{taskId}/context` 可预览下一轮将收到的完整上下文与 token 指标。
- **Token 用量可观测**：每次模型调用发布 `TOKEN_USAGE` 事件，统一输出输入 / 输出 / 缓存命中 / 合计 / 命中率，并按 source、model 汇总；`GET /v1/tasks/{id}/usage` 给任务级明细，`GET /v1/usage/summary` 给进程级汇总。

### 交付物（这是本项目的重点）
- **10 个内置交付物 Bot**，任务完成后自动生成、校验并持久化对应格式的 Artifact。
- **全本地预览**：draw.io / Excalidraw / Mermaid / Open Design / SVG / Markdown / HTML 全部在控制台本地渲染，**不依赖任何外部 Viewer，不访问外网**。
- **可编辑**：手动改正文存为新版本；或「AI 编辑」用自然语言迭代修改，结果回到**同一 artifactId 的新版本**。
- **PPTX 数据页**：Markdown 表格自动转成原生可编辑 PowerPoint 表格（主题表头、隔行底色，最多 6 列 × 6 行），汇报里的数据/对比页不再只能写成要点。
- **质检与自动修复**：生成后先做结构校验 + 10 种格式的质量评分（密度 / 结构 / 连接性），失败项带着行号与修复提示回喂模型自动重渲染，最多 2 轮；产物显示质量分与修复轮数，Mermaid 由逐行语法检查器校验而非只看首行关键词。
- **本地格式互转**（不需要 LLM）：Markdown ↔ 思维导图、Markdown ↔ PPTX、思维导图 → draw.io / Excalidraw、系统架构图 → draw.io / SVG、Mermaid → draw.io / Excalidraw、HTML → Open Design。

### 工具、技能与安全
- **Tool Runtime**：注册表 + 调用器 + 策略 / 审批 / 幂等 / 审批恢复桥接；内置 shell、fs、http、memory、task、browser、artifact、skill 工具，MCP 工具可同步。
- **Skill Runtime**：Markdown + YAML 技能加载、注册、渲染，支持 Teach by Demonstration 生成**默认禁用**的草稿。
- **第三方扩展安装与管理**：控制台「技能与工具」页可安装 MCP（Streamable HTTP / SSE）、第三方技能与自定义 HTTP 工具，并提供编辑、启停、同步、删除的完整管理面板。MCP / 自定义工具自动进入工具目录并复用策略 / 审批 / 审计；技能写入受管目录并即时生效、重启可恢复。`stdio` MCP 默认关闭（会启动本地进程），需显式开启。
- **PolicyEngine**：代码级规则 + Auto Review + HITL 审批；`ALLOW_ALWAYS` 会生成带工具、参数模式、路径作用域和 TTL 的授权规则，而不是「永远允许」。

### 调度与协作
- **Routine Engine**：CRON / INTERVAL / WEBHOOK / EVENT，持久化调度、幂等、分布式锁、执行记录。
- **多 Bot 协作**：一次请求交给多个 Bot 并行 / 串行执行，完成后自动汇总为最终交付物。
- **定时任务**：控制台可视化 CRON / 固定间隔，可启停、立即执行。

### 工程化
- REST + SSE API、RFC 7807 错误、Actuator / Micrometer / OTel、Docker Compose、CI。
- 统一 `DocumentStore`（内存 / MongoDB Reactive），20 个集合，Repository 层强制租户隔离。
- **零依赖离线可跑**：无 MongoDB、无 Redis、无 API Key 也能演示与测试全部主链路。
- **ChatGPT / WorkBuddy 风格控制台**：左侧导航（新对话 / 知识库 / 定时任务 / Bot 专家 / 技能与工具 / DeepSeek 能力 / 调试）+ 对话主区 + 圆角输入卡；侧栏独立固定并可滚动，页面滚动时导航始终可见；高级调试能力收进侧边抽屉，支持深色/浅色一致的简洁视觉与移动端单列。
- **会话历史与分享**：左侧「最近会话」同时展示普通会话与大脑 Bot 任务（🧠），点击即可回看消息/产物或打开协调详情；新增「历史会话」一级页面，支持按会话 ID / 标题查找、分页加载全部历史、复制完整会话 ID，并支持 `?conversationId=conv_xxx` 链接直接打开指定会话；历史页同时列出普通会话与大脑任务（大脑任务显示状态并可打开协调详情），与「最近会话」保持一致；聊天头部展示完整会话 ID、可一键复制，并可生成只读分享页（本地 `/share/chat/{token}`）。
- **会话级 SSE 订阅**：控制台「会话 SSE」页面按会话 ID 订阅；首屏回放该会话全部任务的已发生事件，随后持续推送，客户端按 `Last-Event-ID` 断线续传；群聊多 Bot 与大脑派生子任务自动归并，事件行携带 Bot 名称/颜色并可按 Bot 过滤，连续文本增量自动合并为可读消息。
- **消耗统计**：控制台「消耗统计」页面按当前用户展示累计 Token、输入/输出、缓存命中/未命中/写入、推理 Token、调用次数、平均每次 Token、真实/估算调用占比；按模型、来源、Bot、任务、每日趋势（最近 30 天）拆分，并列出最近 100 次模型调用明细（时间/模型/来源/Bot/任务/输入/输出/缓存/合计/真实或估算）。后端提供租户级 `GET /v1/usage/overview`。
- **控制台导航**：定时任务、Bot 专家、技能与工具、DeepSeek 能力已从调试抽屉提升为一级入口；SSE/任务/审批/系统等仍在调试面板。
- **定时任务 CRUD**：列表默认收起，新建/编辑统一弹框；支持创建、编辑、暂停/启用、立即执行、删除，列表展示 Bot、触发表达式、时区、下次触发与提示词。
- **扩展新建弹框**：技能与工具页顶部提供「新建 MCP / 新建技能 / 新建自定义工具」，统一在弹框中填写并即时刷新。
- **Google / OpenAI 风格界面**：浅灰侧栏、白色工作区、黑色主按钮、轻边框卡片与克制的蓝/绿状态色，减少深色与高饱和视觉噪音。
- **知识库**：创建知识库、上传 Markdown/PDF/DOCX/XLSX/PPTX 等文档，对话时自动作为上下文注入（可被 AgentScope / Spring AI / 大脑 Bot 使用）。
- **交付物转在线**：预览弹窗一键生成在线地址（默认本地 `/share/{token}`，可切 S3/KS3 公网 URL），支持复制链接与撤销。

---

## 内置交付物 Bot

| Bot | 输出格式 | 扩展名 | 说明 |
| --- | --- | --- | --- |
| HTML 交付物 Bot | `html` | `.html` | 单文件、内联 CSS、响应式、打印友好 |
| Markdown 交付物 Bot | `markdown` | `.md` | 标题层级 + 要点 + 结论，结构清晰 |
| 思维导图 Bot | `mindmap` | `.mindmap.json` | XMind 风格：多级分支、备注、标签、标记、关联线、主题色板 |
| 系统架构图 Bot | `architecture` | `.architecture.json` | C4 / 分层：groups/nodes/edges，5 套主题，自动布局，可导出 draw.io / SVG |
| draw.io 图表 Bot | `drawio` | `.drawio` | **任意** draw.io 图表：流程、BPMN、UML、ER、网络、泳道、线框图… |
| SVG 矢量图 Bot | `svg` | `.svg` | 可直接打开编辑的矢量图，安全预览（剥离脚本 / 事件 / foreignObject） |
| Mermaid 图表 Bot | `mermaid` | `.mmd` | flowchart / sequenceDiagram / classDiagram / stateDiagram / gantt |
| Open Design 设计稿 Bot | `open-design` | `.open-design.json` | canvas / theme / elements 的 UI 设计稿，本地 SVG 渲染 |
| PPT 演示文稿 Bot | `pptx` | `.pptx` | 16:9 真实 PPTX：封面、议程、章节页、讲者备注、原生表格页；5 模板 × 7 主题 |
| Excalidraw 白板 Bot | `excalidraw` | `.excalidraw` | 手绘风白板，元素可直接编辑 |

<p align="center">
  <img src="docs/screenshots/console-brain-completed.png" width="49%" alt="大脑 Bot 协调与汇总">
  <img src="docs/screenshots/console-drawio-bpmn-preview.png" width="49%" alt="draw.io BPMN 本地预览">
</p>

---

## 系统架构

```mermaid
flowchart TB
  subgraph Client["客户端"]
    C1["Web 控制台（/ 或 /console）"]
    C2["REST / SSE 集成方"]
  end

  subgraph Platform["平台层"]
    B["Bot / Chat / Task API"]
    BR["大脑 Bot（拆解 · 派发 · 汇总）"]
    EN["多 Bot 协作（并行 / 串行）"]
  end

  subgraph Agent["Agent 智能层"]
    RT["AgentRuntime 抽象"]
    AS["AgentScope 2.0.4 Adapter"]
    SA["Spring AI 2.0.2 Adapter"]
    DE["Deterministic（离线）"]
  end

  subgraph Cognitive["认知层"]
    CTX["ContextAssembler（token 预算）"]
    MEM["L1~L4 记忆 + 向量召回"]
    SK["Skill Runtime"]
  end

  subgraph Exec["执行与安全层"]
    TR["Task Runtime（CAS · 租约 · 重试）"]
    TL["Tool Registry / Invoker"]
    POL["PolicyEngine · 审批 · 沙箱"]
    RTN["Routine Engine"]
  end

  subgraph Output["产物层"]
    DL["交付物校验"]
    AR["Artifact（版本 + 校验和）"]
    SSE["事件日志 + SSE 实时流"]
  end

  Client --> Platform --> Agent --> Cognitive --> Exec --> Output
  Output --> SSE --> Client
```

**执行链路**：`POST /v1/bots/{botId}/tasks` → 任务入队 → Worker 以 CAS 抢占租约 → 装配上下文 → Agent Runtime 执行（工具 / 技能 / 审批可介入） → 交付物生成与校验 → Artifact 落库 → 全程事件写入 `platform_events` 并经 SSE 推送。

更细的模块边界、状态机与双框架适配细节见 [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md) 与 [docs/AGENT-RUNTIME.md](docs/AGENT-RUNTIME.md)。

---

## 快速开始

### 环境要求

| 依赖 | 版本 | 是否必需 |
| --- | --- | --- |
| JDK | 21+ | 必需 |
| Maven | 3.9+ | 必需 |
| MongoDB | 7 | 可选（默认内存模式） |
| Redis | 7 | 可选（默认进程内协调） |
| Docker | 24+ | 可选（一键部署） |
| DeepSeek API Key | — | 可选（无 Key 自动降级为确定性模型） |

### 三条命令跑起来

```bash
git clone <your-fork-url> autobot && cd autobot
mvn -DskipTests package
java -jar target/autobot-platform-1.0.0-SNAPSHOT.jar
```

打开 **<http://localhost:8080/>**（或 `/console`）即可使用内置的联调 & 测试控制台。

健康检查：

```bash
curl http://localhost:8080/actuator/health
curl http://localhost:8080/v1/system/info
```

> 每个租户首次访问时会自动创建 10 个内置交付物 Bot 与内置技能（默认租户在启动时创建），全部在本地完成，不需要任何外部服务。

### 接入真实模型（DeepSeek）

```bash
export DEEPSEEK_API_KEY=sk-...
mvn -DskipTests package && java -jar target/autobot-platform-1.0.0-SNAPSHOT.jar
```

启动日志出现 `LLM gateway: provider=deepseek ... (DeepSeek)` 即表示已接入真实模型；未配置 Key 时自动使用确定性模型，功能与流程完全一致。

### Docker

```bash
# 仅应用（内存模式，单实例）
docker build -t autobot:latest .
docker run --rm -p 8080:8080 -e DEEPSEEK_API_KEY="$DEEPSEEK_API_KEY" autobot:latest

# 应用 + MongoDB + Redis（mongo 持久化 + redis 协调）
export DEEPSEEK_API_KEY=sk-...
docker compose up --build
```

---

## 五分钟上手

以下命令假设服务运行在 `http://localhost:8080`，租户头使用 `X-User-Id: demo-user`。

**1）拿到一个内置 Bot 的 ID**

```bash
curl -s http://localhost:8080/v1/builtin-bots -H 'X-User-Id: demo-user' \
  | python3 -c 'import json,sys; [print(b["botId"], b["format"]) for b in json.load(sys.stdin)["items"]]'
```

**2）提交一个任务**

```bash
BOT_ID=<上一步的 botId>

curl -s -X POST http://localhost:8080/v1/bots/$BOT_ID/tasks \
  -H 'Content-Type: application/json' -H 'X-User-Id: demo-user' \
  -d '{"goal":"为一次 AI 客服产品发布会写一份 800 字发布说明，包含亮点、升级步骤和风险提示"}'
```

响应里的 `taskId` 就是本次执行标识。

**3）实时观看执行过程**

```bash
TASK_ID=<taskId>
curl -N http://localhost:8080/v1/tasks/$TASK_ID/events
```

你会依次看到 `TASK_QUEUED` → `TASK_STARTED` → `AGENT_PLANNED` → `RUN_STEP_*` → `DELIVERABLE_GENERATING` → `DELIVERABLE_VALIDATED` → `ARTIFACT_CREATED` → `TASK_COMPLETED`。

**4）取回交付物**

```bash
curl -s "http://localhost:8080/v1/artifacts?taskId=$TASK_ID" -H 'X-User-Id: demo-user'
# 下载内容
curl -OJ http://localhost:8080/v1/artifacts/<artifactId>/content -H 'X-User-Id: demo-user'
```

**5）格式互转（可选，本地完成）**

```bash
curl -s http://localhost:8080/v1/artifacts/<artifactId>/conversions -H 'X-User-Id: demo-user'
curl -s -X POST http://localhost:8080/v1/artifacts/<artifactId>/conversions \
  -H 'Content-Type: application/json' -H 'X-User-Id: demo-user' \
  -d '{"targetFormat":"pptx","title":"产品发布汇报"}'
```

**6）多 Bot 协作**

```bash
curl -s -X POST http://localhost:8080/v1/ensembles \
  -H 'Content-Type: application/json' -H 'X-User-Id: demo-user' \
  -d '{"prompt":"设计一套 AI 客服产品的发布材料","formats":["markdown","pptx","mindmap"],"mode":"parallel","aggregationFormat":"markdown"}'
```

**7）一键冒烟全部功能**

```bash
python3 scripts/verify-e2e.py http://127.0.0.1:8080
```

---

## 双 Agent 框架适配

Agent 层不绑定具体框架。三个 Runtime 实现同一个 `AgentRuntime` 接口，共享上下文装配、工具调用、事件模型与交付物管线：

| Runtime | 说明 | 适用场景 |
| --- | --- | --- |
| `agentscope` | 每个 Run 构造独立 `io.agentscope.core.ReActAgent`，原生事件经 `AgentScopeEventTranslator` 转为平台事件 | 默认；需要 ReAct 推理链 |
| `spring-ai` | `ChatClient` 流式对话，工具以 `ToolCallback` 桥接到 `ToolInvoker` | 已在 Spring 生态内 |
| `deterministic` | 确定性离线实现，输出可重复 | CI、演示、无 Key 环境 |

切换方式有两种：

```yaml
# 全局默认
grokbot:
  agent:
    framework: spring-ai   # agentscope | spring-ai | deterministic
```

```bash
# 单任务指定
curl -X POST http://localhost:8080/v1/bots/$BOT_ID/tasks \
  -H 'Content-Type: application/json' \
  -d '{"goal":"Summarise the release notes","framework":"spring-ai"}'
```

框架不可用时会按 `grokbot.agent.fallback-to-deterministic` 自动降级，保证任务不因配置缺失而全部失败。新增框架只需实现 `AgentRuntime` 并注册工厂，详见 [docs/AGENT-RUNTIME.md](docs/AGENT-RUNTIME.md)。

---

## 配置说明

配置优先级：命令行参数 > 环境变量 > `application.yml`。常用环境变量见 [`.env.example`](.env.example)。

### 核心环境变量

| 变量 | 默认值 | 说明 |
| --- | --- | --- |
| `DEEPSEEK_API_KEY` | 空 | 模型 Key；为空时自动降级为确定性模型 |
| `GROKBOT_LLM_PROVIDER` | `deepseek` | `deepseek` / `spring-ai` / `deterministic` |
| `GROKBOT_LLM_BASE_URL` | `https://api.deepseek.com` | OpenAI 兼容端点 |
| `GROKBOT_LLM_MODEL` | `deepseek-flash` | 模型名，可改为 `deepseek-chat` 等 |
| `GROKBOT_LLM_REASONING_EFFORT` | `high` | 默认推理强度：`minimal`/`low`/`medium`/`high`/`max`，请求可用 `reasoningEffort` 覆盖 |
| `GROKBOT_AGENT_FRAMEWORK` | `agentscope` | 默认 Agent Runtime |
| `GROKBOT_PERSISTENCE_MODE` | `memory` | `memory` / `mongo` |
| `GROKBOT_COORDINATION_MODE` | `memory` | `memory` / `redis` |
| `GROKBOT_API_TOKEN` | 空 | 设置后所有 API 需 `Authorization: Bearer <token>` |

### 关键配置项

| 配置 | 默认值 | 说明 |
| --- | --- | --- |
| `grokbot.agent.max-concurrent-runs` | `8` | 并行 Run 上限 |
| `grokbot.agent.run-timeout` | `10m` | 单次 Run 超时 |
| `grokbot.agent.max-iters` | `16` | ReAct 最大迭代 |
| `grokbot.task.max-attempts` | `3` | 任务最大尝试次数 |
| `grokbot.task.lease-duration` | `2m` | 任务租约时长 |
| `grokbot.context.max-tokens` | `8000` | 上下文预算（当前请求不压缩） |
| `grokbot.context.recent-messages` | `24` | 原文保留的最近消息数 |
| `grokbot.memory.embedding.provider` | `auto` | `auto` / `hashing` / `spring-ai` |
| `grokbot.memory.ranking.mmr-enabled` | `true` | MMR 多样性重排 |
| `grokbot.approval.auto-review` | `true` | 自动审查开关 |
| `grokbot.deliverable.repair.enabled` | `true` | 校验失败 / 质量阻断时自动修复 |
| `grokbot.deliverable.repair.max-attempts` | `2` | 单次生成最多修复轮数 |
| `grokbot.deliverable.repair.polish-threshold` | `70` | 质量分低于该值时润色一次 |
| `grokbot.sandbox.command-timeout` | `60s` | 沙箱命令超时 |
| `grokbot.artifact.storage` | `local` | `local` / `s3`（兼容 KS3） |
| `grokbot.artifact.public-base-url` | `http://localhost:8080` | 本地分享链接域名 |
| `grokbot.artifact.share-mode` | `local` | 默认分享方式：`local` / `s3` |
| `grokbot.artifact.s3-public-base-url` | 空 | S3/KS3 公网访问前缀 |
| `grokbot.browser.provider` | `http` | `http` / `playwright` |
| `grokbot.skills.locations` | `classpath:skills`、`file:./skills` | 技能目录 |
| `grokbot.skills.install-dir` | `./skills` | 控制台安装技能写入目录 |
| `grokbot.tool.mcp.user-install-enabled` | `true` | 允许控制台/API 安装 MCP |
| `grokbot.tool.mcp.allow-stdio-install` | `false` | 是否允许 stdio MCP（会启动本地进程） |
| `grokbot.tool.custom.install-file` | `./data/custom-tools.json` | 自定义 HTTP 工具持久化文件 |
| `grokbot.security.default-user-id` | `demo-user` | 无租户头时的默认用户 |

完整配置表、Mongo 索引建议与生产加固清单见 [docs/OPERATIONS.md](docs/OPERATIONS.md)。

### 持久化与多实例

```yaml
grokbot:
  persistence:
    mode: mongo          # memory | mongo
  coordination:
    mode: redis          # memory | redis
spring:
  mongodb:
    uri: mongodb://localhost:27017/autobot
  data:
    redis:
      host: localhost
      port: 6379
```

> Spring Boot 4 的 MongoDB 配置前缀是 `spring.mongodb.*`（不是 3.x 的 `spring.data.mongodb.*`）。

启用 `mongo` + `redis` 后：Redisson 分布式锁保护调度与队列消费，Redis Pub/Sub 让 SSE 跨 Pod 推送，Redis Streams 承载任务队列，任务租约 + 心跳 + 启动恢复保证 Pod 崩溃后任务被重新接管。

---

## 能力详解

### 上下文工程与四层记忆

每次 Run 的上下文由 `AgentContextAssembler` 统一装配，按 token 预算分配份额，超预算时按 `source → memory → attachment → artifact → recent` 顺序压缩，**摘要与当前请求永不丢弃**。

| 层 | 内容 | 写入 / 读取 |
| --- | --- | --- |
| L1 工作记忆 | 当前会话的短期事实、约束 | 每轮写入，主链召回，默认 12h 过期 |
| L2 情景记忆 | 历史任务的结论与过程摘要 | 异步提取，默认仅本会话召回 |
| L3 语义记忆 | 稳定事实与偏好 | 异步提取，支持跨会话召回 |
| L4 交付物记忆 | Artifact 引用与版本关系 | 随 Artifact 创建 / 升版登记 |

记忆可浏览、固定、删除（同步清理向量与 L1）：`GET /v1/memories/all`、`POST /v1/memories/{id}/pin`、`DELETE /v1/memories/{id}`。

### 工具、技能与 MCP

- **内置工具**：`shell`、`fs`、`http`、`memory`、`task`、`browser`、`artifact`、`skill`，以及进程内 MCP 风格的 `deliverable.preview`、`deliverable.edit`。
- **HTTP 白名单**：`grokbot.tool.http.allowed-hosts` 控制可访问主机，避免模型随意出网。
- **技能**：Markdown + YAML 描述，放在 `src/main/resources/skills` 或 `./skills`，支持热重载（`POST /v1/skills/reload`）与导出（`GET /v1/skills/{id}/markdown`）。
- **Teach by Demonstration**：`POST /v1/skills/drafts` 用录制的操作步骤生成**禁用且待复核**的技能草稿，人工确认后再启用。

### 审批与沙箱

高风险工具不会静默执行：`PolicyEngine` 先判定风险等级，`auto-review` 可自动放行低风险操作，其余进入 HITL 审批。

```bash
# 查看待审批
curl -s http://localhost:8080/v1/approvals -H 'X-User-Id: demo-user'
# 决策：ALLOW_ONCE | ALLOW_ALWAYS | DENY
curl -s -X POST http://localhost:8080/v1/approvals/<approvalId>/decision \
  -H 'Content-Type: application/json' -H 'X-User-Id: demo-user' \
  -d '{"decision":"ALLOW_ONCE","decidedBy":"alice"}'
```

`ALLOW_ALWAYS` 不会产生「永远允许」：服务端创建带**工具、参数模式、路径作用域、TTL** 的 `ApprovalRule`。

沙箱提供路径 jail、超时强杀与状态机：

```bash
curl -s -X POST http://localhost:8080/v1/sandboxes -H 'Content-Type: application/json' -d '{}'
curl -s -X POST http://localhost:8080/v1/sandboxes/<sandboxId>/commands \
  -H 'Content-Type: application/json' -d '{"command":"ls -la && echo ok"}'
```

> 本地沙箱是**开发用隔离**，不等价于 Firecracker microVM；接口按 Provider 模式设计，生产可替换为集群化实现。

### 定时任务与多 Bot 协作

```bash
# 每天 09:00（Asia/Shanghai）执行技能
curl -s -X POST http://localhost:8080/v1/routines \
  -H 'Content-Type: application/json' -H 'X-User-Id: demo-user' \
  -d '{"name":"Daily health","botId":"'$BOT_ID'","skillId":"weekly-account-health","triggerType":"CRON","triggerExpression":"0 0 9 * * *","timezone":"Asia/Shanghai"}'
```

支持 `CRON` / `INTERVAL` / `WEBHOOK` / `EVENT` 四种触发方式，具备幂等、分布式锁与执行记录；Webhook 通过 `X-Routine-Token` 校验。

多 Bot 协作（`POST /v1/ensembles`）支持并行 / 串行两种模式，完成后调用 LLM 汇总（离线时确定性回退），汇总结果同样落库为交付物。

### 交付物编辑与格式互转

- **手动编辑**：`PUT /v1/artifacts/{id}` 保存为同一 artifactId 的新版本。
- **AI 编辑**：`POST /v1/artifacts/{id}/ai-edits` 提交自然语言指令，异步执行；`GET .../ai-edits/{editId}` 查询进度，完成后 `newVersion` 指向新版本。
- **连续对话**：对同一 `conversationId` 继续发消息，平台自动带上上一版交付物，Bot 在原有基础上修改。
- **打包下载**：`GET /v1/chats/{conversationId}/artifacts/archive` 返回 ZIP（含 `manifest.json`）。
- **格式互转**：本地解析 / 生成，无需 LLM，转换结果记录 `generator=conversion` 与来源元数据。

### DeepSeek 全家桶能力

平台代理 DeepSeek 应用 API，控制台「DeepSeek 能力」页可直接使用：

| 能力 | 接口 | 说明 |
| --- | --- | --- |
| 联网搜索 | `POST /v1/deepseek/search` | 结构化结果，可带正文 |
| 阅读链接 | `POST /v1/deepseek/fetch` | 返回标题 + Markdown 正文 |
| 内容安全 | `POST /v1/deepseek/safety/check` | `safety_check: high` 审核 |
| 语音识别 | `POST /v1/deepseek/asr` | WAV / Ogg Opus |
| 语音合成 | `POST /v1/deepseek/tts` | 流式音频 |
| OCR | `POST /v1/deepseek/ocr` | PDF / Office / 图片按页返回 |
| 文件上传 | `POST /v1/deepseek/files` | 返回 `file_id` |

对话接口支持 `webSearch` / `readUrl` / `safetyCheck` 开关；包含「新闻 / 热点 / 最新 / 实时 / 搜索」等意图的请求会**自动联网**并把来源注入任务目标。

---

## API 概览

Base URL `http://localhost:8080`。租户由 `X-User-Id` 解析（默认 `demo-user`）；配置 `grokbot.security.api-token` 后需 Bearer Token。错误统一为 RFC 7807 `ProblemDetail`，稳定 `code`：`NOT_FOUND` / `INVALID_REQUEST` / `CONFLICT` / `POLICY_DENIED` / `APPROVAL_REQUIRED` / `RUNTIME_ERROR`。

| 分组 | 代表接口 |
| --- | --- |
| 系统 | `GET /v1/system/info`、`GET /actuator/health`、`GET /actuator/metrics`、`GET /actuator/prometheus` |
| 用量 | `GET /v1/usage/summary`、`GET /v1/tasks/{taskId}/usage`、SSE `TOKEN_USAGE` 事件 |
| 知识库 | `/v1/knowledge-bases`、`/{id}/documents`（multipart 上传/列表/删除） |
| 在线分享 | `POST /v1/artifacts/{id}/share`、公开 `GET /share/{token}` |
| 会话历史/分享 | `GET /v1/chats`、`POST /v1/chats/{id}/share`、公开 `GET /share/chat/{token}` |
| 扩展安装 | `GET/POST /v1/mcp/servers`、`POST /v1/mcp/servers/{id}/sync`、`POST /v1/skills/install`、`DELETE /v1/skills/{skillId}`、`GET/POST /v1/tools/custom` |
| Bot | `POST/GET/PATCH/DELETE /v1/bots`、`GET /v1/builtin-bots`、`POST /v1/bots/route` |
| Chat | `POST /v1/bots/{botId}/chats`、`POST /v1/chats/{id}/messages`、`GET /v1/chats/{id}/artifacts/archive` |
| Task | `POST /v1/bots/{botId}/tasks`、`GET /v1/tasks/{id}`、`.../pause`、`.../resume`、`.../cancel`、`.../retry` |
| SSE | `GET /v1/tasks/{id}/events`（`Last-Event-ID` 续传）、`GET /v1/users/me/events` |
| 交付物 | `POST /v1/deliverables`、`GET /v1/deliverables/formats`、`POST /v1/ensembles` |
| 产物 | `GET /v1/artifacts`、`.../content`、`.../versions`、`.../conversions`、`.../ai-edits` |
| 附件 | `POST /v1/attachments`、`POST /v1/attachments/{id}/deliverables` |
| 审批 / 沙箱 | `GET/POST /v1/approvals`、`POST /v1/sandboxes/{id}/commands` |
| 技能 / 记忆 / 工具 | `/v1/skills`、`/v1/memories`、`/v1/tools` |
| 定时任务 | `/v1/routines`、`POST /v1/routines/webhooks/{id}` |
| 模型配置 | `GET/PUT /v1/settings/llm`（控制台可改，即时生效，Key 掩码显示） |

SSE 帧格式示例：

```
id: 42
event: AGENT_THINKING
data: {"eventId":"evt_...","sequence":42,"taskId":"task_...","runId":"run_...","eventType":"AGENT_THINKING","payload":{"content":"..."},"timestamp":"2026-11-12T08:00:00Z"}
```

完整请求 / 响应示例、事件类型目录与错误码见 [docs/API.md](docs/API.md)。

---

## 测试与质量

```bash
mvn test        # 全部单元测试 + 集成测试（离线，无需外部服务）
mvn verify      # CI 使用的完整校验
```

| 测试 | 覆盖内容 |
| --- | --- |
| 模块单元测试 | 状态机、CAS 抢占、策略引擎、Cron、沙箱越权、Skill 解析、工具幂等、记忆召回、事件回放 |
| `MindMapCodecTest` | Markdown ↔ 思维导图双向转换、XMind `content.json` 导入、标记 / 关联线与 draw.io / Excalidraw 渲染 |
| `PptxMarkdownReaderTest` | Markdown → PPTX → Markdown 往返，校验标题、要点与讲者备注 |
| `DeliverableIntegrationTest` | 10 个内置 Bot、全部格式生成、格式互转、架构图转换、附件转换、多 Bot 汇总 |
| `MultiFrameworkTaskTest` | 同一任务分别由 `agentscope` / `spring-ai` / `deterministic` 执行 |
| `ApiIntegrationTest` | 真实 Spring 上下文跑通 Bot → Task → SSE → Chat → Sandbox → Artifact → Skill → Memory |
| `scripts/verify-e2e.py` | 针对运行中实例的端到端冒烟，仅依赖 Python 标准库 |

CI（`.github/workflows/ci.yml`）在 `ubuntu-latest` + Temurin 21 上执行 `mvn -B -ntp verify`。

---

## 部署

### 单机（默认）

内存持久化 + 进程内协调，适合开发、演示与单机试用。重启会丢状态，请勿直接暴露公网。

### Docker Compose

```bash
export DEEPSEEK_API_KEY=sk-...
docker compose up --build
```

compose 默认 `persistence=mongo`、`coordination=redis`，并带健康检查；应用镜像以非 root 用户运行，内置 `/actuator/health` HEALTHCHECK。

### 生产前必读

默认配置**不是**生产配置，至少需要：

1. 接入 IAM / OAuth2 与真实租户隔离，不要信任来自不可信入口的 `X-User-Id`；
2. 将本地沙箱替换为 Firecracker / 独立 Sandbox 集群；
3. MongoDB 副本集 + Redis 高可用，规划事件与任务集合的 TTL / 归档；
4. 开启 Auto Review + 审批，高风险工具（shell / browser / 文件写）保持 `HIGH`；
5. 配置限流、出口网络策略、OTel 采样与集中日志告警。

完整清单见 [docs/PRODUCTION-READINESS.md](docs/PRODUCTION-READINESS.md) 与 [docs/OPERATIONS.md](docs/OPERATIONS.md)。

### 可观测性

- `GET /actuator/health`：存活 / 就绪；
- `/actuator/metrics`、`/actuator/prometheus`：Micrometer 指标；
- `micrometer-tracing-bridge-otel` 已引入，采样率默认 0，按需开启；
- 审计：`platform_events` 全量事件、`agent_runs` 每次执行、`approvals` / `approval_rules` 决策记录。

---

## 项目结构

```
src/main/java/com/example/grokbot/
├── bot/ chat/                  # 平台层：Bot 身份、会话
├── brain/                      # 大脑 Bot：拆解 / 派发 / 汇总
├── agent/                      # AgentRuntime / 工厂 / 编排 / 协作协议
├── task/                       # Task Runtime：CAS、租约、队列、重试
├── context/                    # 上下文装配、滚动摘要、L1 写入
├── memory/ skill/ tool/        # 认知与能力层
├── deliverable/                # 10 个交付物 Bot、校验、互转、协作
├── deepseek/ attachment/       # DeepSeek 能力代理、附件解析
├── routine/ approval/ sandbox/ artifact/   # 执行与安全层
├── event/                      # 事件模型 + SSE
├── infrastructure/             # 配置、DocumentStore、协调、模型网关
├── interfaces/http/            # REST / SSE / DTO / 异常 / 租户
└── common/                     # 枚举、错误、工具
```

技术栈：Java 21、Spring Boot 4.0.8（WebFlux / Actuator / Data MongoDB Reactive / Data Redis Reactive）、AgentScope 2.0.4、Spring AI 2.0.2、Redisson 3.52、Apache POI 5.5、Playwright 1.64（可选）、AWS SDK S3 2.58（可选）。

---

## 扩展指南

### 新增一个交付物 Bot

1. 在 `deliverable/` 下定义新的 `DeliverableFormat`（扩展名、MIME、标签）；
2. 在 `BuiltinBotCatalog` 注册 `BuiltinBotSpec`（名称、系统提示词、示例提示、技能）；
3. 在 `src/main/resources/skills/` 增加对应技能文档；
4. 如需本地预览，在控制台渲染器中增加分支；
5. 在 `DeliverableIntegrationTest` 增加该格式的生成与校验用例。

### 新增 Agent 框架

实现 `AgentRuntime`（输入 `AgentExecutionContext`，输出事件流与结果），在工厂中注册并加入 `grokbot.agent.framework` 可选值即可；上下文装配、工具调用、事件映射与交付物管线无需改动。细节见 [docs/AGENT-RUNTIME.md](docs/AGENT-RUNTIME.md)。

### 新增工具

实现 `ToolExecutor` 并注册到 `ToolExecutorCatalog`，提供 `ToolDefinition`（参数 schema、风险等级、默认审批策略）。所有调用都会经过同一套策略与幂等处理。

### 新增技能

在 `skills/` 目录放入 Markdown + YAML front matter 的技能文件，`POST /v1/skills/reload` 热加载。

---

## 文档索引

| 文档 | 内容 |
| --- | --- |
| [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md) | 六大子系统、模块边界、执行链路、状态机 |
| [docs/API.md](docs/API.md) | REST + SSE 接口、请求示例、错误码、断线续传 |
| [docs/OPERATIONS.md](docs/OPERATIONS.md) | 启动、配置项、Mongo / Redis / Docker、切换框架、生产加固 |
| [docs/AGENT-RUNTIME.md](docs/AGENT-RUNTIME.md) | AgentScope / Spring AI 适配细节、事件映射、扩展新框架 |
| [docs/MINDMAP.md](docs/MINDMAP.md) | 思维导图 Bot、XMind 风格 JSON、Markdown ↔ 脑图 / PPT 互转 |
| [docs/ARCHITECTURE-BOT.md](docs/ARCHITECTURE-BOT.md) | 系统架构图 Bot、C4 / 分层 JSON、SVG / draw.io 导出 |
| [docs/PPTX-DESIGN.md](docs/PPTX-DESIGN.md) | PPT 模板、主题、图标、封面配图、MCP / 技能图片交接 |
| [docs/PRODUCTION-READINESS.md](docs/PRODUCTION-READINESS.md) | 上线前的安全、隔离、限流、持久化清单 |
| [IMPLEMENTATION.md](IMPLEMENTATION.md) | 实现总览与能力对照 |

---

## 常见问题

| 现象 | 排查方向 |
| --- | --- |
| 任务一直 `QUEUED` | 检查队列 Worker 日志；内存模式下 Worker 在应用进程内 |
| 任务卡在 `WAITING_APPROVAL` | `GET /v1/approvals` 查看待审批，或调整 `grokbot.approval.auto-review` |
| SSE 收不到事件 | 确认订阅的是任务创建之后的 `taskId`；断线用 `Last-Event-ID` 重连 |
| 启动报 Mongo 连接失败 | 默认 `memory` 模式不应连接 Mongo，检查是否切换了模式与 URI |
| 端口 8080 被占用 | `lsof -i :8080` 后更换端口：`--server.port=8081` |
| 真实模型 401 / 404 | 校验 `DEEPSEEK_API_KEY`、`GROKBOT_LLM_BASE_URL`、`GROKBOT_LLM_MODEL` |
| 沙箱命令被拒绝 | 命中策略引擎危险规则，属安全设计；按需配置审批规则 |
| 想看内置 Bot 列表 | `GET /v1/builtin-bots`，或打开 `http://localhost:8080/` |

更多排障见 [docs/OPERATIONS.md](docs/OPERATIONS.md#10-常见问题)。

---

## 已知限制与路线图

**已知限制**

- 默认 `memory` 持久化 + 进程内协调，重启丢状态，仅适合单实例；
- 默认无强认证，`X-User-Id` 可被伪造，公网部署前必须加固；
- 本地沙箱不是安全边界，不提供内核级隔离；
- 向量检索默认在内存中完成，大规模场景建议接入 Milvus；
- 多语言 / 多模态能力取决于所接入的模型端点；
- 本项目是**基于公开产品资料推导的独立实现**，不包含也不复制任何闭源产品源码。

**路线图**

- [ ] 更完整的 MCP 客户端与工具市场式注册
- [ ] 事件回放与任务时间线的可视化审查界面
- [ ] 更细粒度的租户配额与成本核算（按 token / 按任务）
- [ ] 交付物模板市场与团队级共享
- [ ] Kubernetes Helm Chart 与水平扩缩容示例

---

## 贡献指南

欢迎 Issue 与 Pull Request。提交前请确认：

1. **先讨论再动手**：较大改动请先开 Issue 说明动机与方案，避免重复劳动。
2. **保持测试通过**：`mvn verify` 必须全绿；新功能附带对应测试。
3. **遵循现有风格**：Java 21 语法（record / sealed / pattern matching）、构造器注入、Reactive 链中不阻塞、包内命名与现有代码一致。
4. **同步文档**：涉及 API 的改动更新 `docs/API.md`；涉及配置的改动更新 `docs/OPERATIONS.md` 与本文件。
5. **提交信息**：一句祈使句概括改动，正文说明「为什么」而非「做了什么」。

```bash
git checkout -b feat/your-feature
mvn verify
git commit -m "feat: add quarterly report deliverable bot"
```

发现问题请附上：复现步骤、期望行为、实际行为、`GET /v1/system/info` 输出与相关日志片段。

---

## 许可证与致谢

本项目以 **Apache License 2.0** 发布。

<!-- TODO(开源发布前): 在仓库根目录补充 LICENSE 文件（Apache-2.0 全文），并确认版权持有者署名。 -->

### 致谢

AutoBot 的实现建立在大量优秀开源项目之上：

- [Spring Boot](https://spring.io/projects/spring-boot) / [Spring AI](https://spring.io/projects/spring-ai) / [Project Reactor](https://projectreactor.io/)
- [AgentScope](https://github.com/agentscope-ai/agentscope) Java SDK
- [Apache POI](https://poi.apache.org/)、[Redisson](https://redisson.org/)、[Playwright](https://playwright.dev/)、[AWS SDK for Java](https://aws.amazon.com/sdk-for-java/)
- 交付物格式与表达方式参考：[draw.io](https://www.drawio.com/)、[Excalidraw](https://excalidraw.com/)、[Mermaid](https://mermaid.js.org/)、[XMind](https://xmind.app/)、[C4 model](https://c4model.com/)、[Structurizr](https://structurizr.com/)、[D2](https://d2lang.com/)、[PlantUML](https://plantuml.com/)

### 免责声明

本项目用于架构研究与工程实践，与 xAI 及 Grok Bot 无任何隶属、授权或背书关系；文中对公开产品能力的引用仅作背景说明，所有代码均为独立实现。
