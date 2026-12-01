# AutoBot：Grok Bot 架构研究与实现

> **实现品牌说明**：本仓库的实现统一命名为 **AutoBot**（原 GrokBot 架构复刻）；下文保留对 Grok Bot 公开产品/架构的研究与引用，内部 Java 包名仍为 com.example.grokbot。

> ⚠️ **部署边界（务必阅读）**：本仓库默认是**本地开发/演示模式**：`persistence=memory`、`coordination=memory`、`security.api-token` 为空、`sandbox=local`。这意味着重启丢状态、`X-User-Id` 可被伪造、本地 Shell 沙箱不是安全边界。**公网、多租户或生产部署前**，请先按 [docs/PRODUCTION-READINESS.md](docs/PRODUCTION-READINESS.md) 完成认证、租户隔离、网络出口、沙箱隔离、限流与持久化加固；不要把默认配置直接暴露到互联网。

这次我们不把 Grok Bot 当作一个普通的聊天机器人来研究，而是把它当作一个完整的 Persistent Agent Platform（持久化智能体平台）。

研究目标是三个：

1. 还原 Grok Bot 的产品架构、运行机制和核心技术设计。
2. 分析每个核心模块背后的实现方式，落实到 Java 接口、数据结构、执行流程和代码。
3. 形成一套可以基于 Java 21、Spring Boot 4.0.8、WebFlux、AgentScope 2.0.4 实现的生产级架构。

先明确一个重要边界：目前能够查到的是 xAI 发布的产品介绍、架构设计文章和使用文档，并非 Grok Bot 的完整内部源代码。因此，下面会明确区分：

- 官方事实：官方公开文档明确描述的能力和架构。
- 技术推断：根据产品行为推导出的可能实现。
- 复刻实现：我们设计的可以实际编译、运行和部署的 Java 实现，不冒充 Grok Bot 内部源码。

## 一、先还原 Grok Bot 的真实产品定位

[A deep dive into Grok Bot | LavX News](https://images.openai.com/static-rsc-4/wVEz0qK72bSAQ2_La8FCv7jctaKq9DRdJPtl8At9Zi8wMEVF0CaIq7LRj1HKyH9OBY4ank4ui7VjATDxbx1yPoeUTVCPNWvNESfatk3d4yH9Z5wWcD-_SHqsVzm-s0WoD0eBbjx40aUqU0p_BTqF0EstiChZmo39KXAqyzj87d0?purpose=inline)

Grok Bot

2026-08-11 正式发布 Beta

xAI · 持久化、多智能体、云端计算机

[官方发布公告](https://x.ai/news/introducing-grok-bot?_bhlid=a209b7359791d87925e0e791c735d37b4f98fa75\&utm_source=chatgpt.com)

官方对 Grok Bot 的定位是：

> Your team of always-on agents.

它不是简单地让一个 LLM 调用几个 Function，而是让用户拥有一组长期存在、能够自主执行工作的 AI 同事。

官方公开的五个核心产品对象非常重要：

| 核心对象     | 职责                                       |
| -------- | ---------------------------------------- |
| Bot      | 有身份、记忆、运行环境和工具的持久化 Agent                 |
| Chat     | 用户与 Bot 之间的交互界面                          |
| Prompt   | 一次性指令、可复用 Skill 或自动触发的 Routine           |
| Tool     | API、Connector、Shell、Browser、Computer Use |
| Artifact | 文档、设计、代码、数据等持久化工作成果                      |

这五个对象实际上已经给出了整个平台的领域模型。

[image](https://www.google.com/s2/favicons?domain=https://x.ai\&sz=32)

SpaceXAI+1



这里有一个非常关键的设计：Grok Bot 的核心对象是 Bot，而不是 Chat Session。

传统 ChatGPT 式架构：

```
User
  └── Conversation
        └── Message
              └── LLM Request
```

Grok Bot 式架构：

```
User
  └── Bot
        ├── Identity
        ├── Memory
        ├── Runtime
        ├── Tools
        ├── Skills
        ├── Routines
        ├── Chats
        ├── Tasks
        └── Artifacts
```

这意味着一个 Bot 可以存在很长时间，拥有多个 Chat，持续接收新任务，并且在不同任务之间保持自己的工作上下文。

这是我们设计新平台时应该优先采用的架构原则。

## 二、Grok Bot 完整技术架构还原

### 2.1 总体架构

结合官方产品说明、持久化 Agent 设计文章以及云端计算机文档，可以将它拆解为以下逻辑架构。

[Inside Perplexity Computer: Reverse Engineering a Multi-Model AI Agent From Within | by Yang Fan | Medium](https://images.openai.com/static-rsc-4/BNmec_4XLa75XzB5h6rHPA226167fpdsbmqoyTz0VA1DAVU39HH3FCHpotyy93unWGGtMOQyjWB-UNVNu5eyMZCcFNLdB9QpTTMdIrCyQAdcNqFo5YdtwCPAT0h1NCMSCz4y_xNPH7KAQI5kK4IyGnVLtKORBm_CeMc83sXCXmI?purpose=inline)

[medium.com](https://medium.com/%40sailcpu/inside-perplexity-computer-reverse-engineering-a-multi-model-ai-agent-from-within-e122a5d5d4fa?utm_source=chatgpt.com)

## Grok Bot 逻辑架构

1\. Client Layer

Desktop · Mobile · Chat · Computer Preview · Human Takeover

2\. Bot Platform Layer

Bot Management

Chat Management

Identity & Profile

Team / Group Chat

Presence & Status

Approval Center

3\. Agent Intelligence Layer

Brain / Orchestrator

Agent Runtime

Multi-Agent Collaboration

Memory Engine

Skill Engine

Routine Engine

4\. Execution Layer

Task Scheduler

Tool Runtime

MCP Runtime

Browser Automation

Shell Runtime

Computer Use

5\. Infrastructure Layer

Persistent Cloud Computer · Browser · Filesystem · Terminal · Network Isolation

Cross-cutting Services

MongoDB · Object Storage · Redis · Event Bus · Observability · IAM · Secrets Vault · Policy Engine

注意：这是基于公开能力还原的逻辑架构，不代表 xAI 内部实际部署拓扑。

### 2.2 官方确认的运行环境

这里需要纠正一个容易产生误解的地方：官方文档明确描述的是每个用户拥有一个持久化云端计算机，所有个人 Bot 共享这台计算机，而不是每个 Bot 都拥有独立的虚拟机。

官方公开的关键机制：

- 云端计算机采用 Firecracker microVM。
- 用户之间的计算环境硬隔离。
- 同一用户的 Bot 共享文件、浏览器登录态和命令行凭证。
- 不同 Bot 有各自的屏幕和工作空间。
- 一个 Bot 同一时间只能执行一个 Computer Use 任务。
- 云端任务不依赖本地电脑持续在线。

[image](https://www.google.com/s2/favicons?domain=https://docs.x.ai\&sz=32)

SpaceXSI Docs+1

重要架构结论

计算环境隔离与 Agent 身份隔离是两个不同的问题。

这对我们的 Java 平台设计非常重要：

```
User A
  └── Cloud Computer A
        ├── Bot A1
        ├── Bot A2
        └── Bot A3

User B
  └── Cloud Computer B
        ├── Bot B1
        └── Bot B2
```

用户级别采用 Sandbox 隔离，Bot 级别采用独立的身份、记忆、任务和工作空间隔离。

这样既能共享用户授权的浏览器登录态，也不会把不同用户的数据混在一起。

### 2.3 六个关键子系统

进一步拆解，真正需要研究的是以下六个子系统。

[Artificial Intelligence | Novarroh](https://images.openai.com/static-rsc-4/2kASrsJ0nqUCo1m_vtfkMm7RveKLDrE5Pw1fad1IAU3TfTCEU8TfA8FIm118HEP8jLQA3geO5F96KnVnZTylsi0dJmasDzSNwr2DoMDXKZapZcFwBl_-KQFeyPE7AjyLkIgjNE6yE37yUlhc0ifB3Kmv6bNDR5LnhCaLvuANT2Y?purpose=inline)

A. Agent Orchestration

负责任务理解、规划、分配、Agent 间通信、结果汇总。主 Agent 类似 Chief of Staff，专业 Agent 负责独立工作。

[Designing Memory Systems for AI Agents Beyond RAG | by Libin Mathew | Mar, 2026 | Medium](https://images.openai.com/static-rsc-4/1IFDyIFRrlnKobVbRuEB4waaCnGSmzqeYKFkJVXkb7uh_1Pgqo66U0MV13T4wY4FNJRQRslhPpT8jgVdOVeIOGm7Wg2CKpvQpowPllIT-KRuDPh-YVbij5AKYbT3XCdsZANTtt6_NtqrbDvEqw5lfB5fZuXkhl2ffMQE4QfghjI?purpose=inline)

B. Memory System

负责 Bot 身份记忆、用户偏好、项目上下文、历史任务经验和长期知识。

[How I built sandboxes that boot in 28ms using Firecracker snapshots - DEV Community](https://images.openai.com/static-rsc-4/Qdo_FdjsutaYdXfGWltdyfCeQ8PXLk3XVTP-SciavCp_-4buIxMjjAbtWLclKpTcSkOSlTKs1YGrr6sL8fcQzeIErfstXFLXsAp6nxYS1WhGH9TaJyfOhneGiIXLM1x0U7fgAFc10pcvtRqvxQHOYIwsdSeh50DyLzPUZgV7kTs?purpose=inline)

C. Computer / Sandbox

提供云端浏览器、终端、文件系统、桌面控制、网络隔离和持久化工作空间。

[Model Context Protocol (MCP) Servers: The Abstraction Layer Powering Agentic AI Workflows | by Himanshu Jain | Feb, 2026 | Medium](https://images.openai.com/static-rsc-4/5wmxE-WMwdYWNtNgq2CkNil9EwGpsNuMAfMJtrtQHHnmsUWoBBJbhGPacHt5o8o3GwzA5_XrXi4GvjTYN8SUEhMBbRUqvp9eSRqGOIGAsnZBNNKLGlTPdLZ_iFF9nqMGyxrXRA--DP2ECCHqrcvsqwk6Lck9siDlLdjepLUsUlI?purpose=inline)

D. Tool / Skill Runtime

管理 MCP、API、Shell、Browser、Computer Use 和可复用 Skill。

[External Event Driven Scheduling in Airflow ·](https://images.openai.com/static-rsc-4/uXLtIbtNKf9bZRXY7t4jxPP4D0lFfZX6nz3dDgSHdTlPh9NrpiAjOiynsHU_qHIyEhjIaIOxNDpFb9m1Qyk-n5TkaDbB3W_HaVBgNGj4mkEIT4Foloo84AMg3n5cUs_2LfNLIoVDE6B3C1dvVUEOwphVsgGTZBHAOP9Cch-gbY8?purpose=inline)

E. Routine Engine

支持定时任务、Webhook、事件触发、自动恢复、重复执行和异常通知。

[Human in the loop | Vidvatta Learning Hub](https://images.openai.com/static-rsc-4/iLGeyKq2rLoIOZlWdKHOYWTpLr9ZL7IKl9DVXp-ngKQppEDsMYPu0ko6fDCwlOtTWdF6SE4SG2eyekYTz-BvWoIjAFCJSz--9OJBjSX4oGHsUvtXPnZJjpjlauWcpC-CkLetyNMRYVjyfQhwn8hkKaVVkZkcayG1rgkv6INCI5s?purpose=inline)

F. Security / Approval

独立评估高风险操作，执行权限控制、人工审批、凭证保护、网络策略和审计。

下面分别研究其技术实现。

## 三、Agent Orchestration：多 Agent 协作引擎

这是整个平台的大脑。

### 3.1 多 Agent 的组织方式

Grok Bot 官方展示的典型模式是：

[yizhiyanhua-ai/fireworks-tech-graph｜GitHub 仓库详情 | 极客日志](https://images.openai.com/static-rsc-4/w0F3voJitAZEER1ie7ofX51Z73pkyr8719c6A626DmsF1x4t4y0pAJX6A1tPejmKcVar-HuwIPaZtEej1vuKnmzs8I1UF4h3r7u-ll_LfsNSpr8Zg08uHRYOyOtija4YjY87ZZZrTVCa6BD-1jzhRh2CUHPOIXm7fCCs-zSXvbQ?purpose=inline)

[zeeklog.com](https://zeeklog.com/github-featured/yizhiyanhua-ai/fireworks-tech-graph?utm_source=chatgpt.com)

```
                  User
                   |
                   v
             Chief of Staff
                   |
          +--------+--------+
          |        |        |
          v        v        v
       Research  Marketing  Engineering
          |        |        |
          v        v        v
       Research  Content    Developer
       Results    Draft      Fix
          |        |        |
          +--------+--------+
                   |
                   v
              Reviewer Bot
                   |
                   v
               Approval
                   |
                   v
                Artifact
```

核心设计原则：

1. Agent 有独立身份。
2. Agent 有自己的长期记忆。
3. Agent 可以拥有不同的 Skills。
4. Agent 可以向其他 Agent 委派任务。
5. Agent 之间能够交换消息和共享项目上下文。
6. 主 Agent 不需要掌握所有执行细节。

### 3.2 为什么不能只使用一个 ReActAgent？

单 Agent 的问题：

- 上下文越来越大。
- 不同业务角色的记忆容易污染。
- 复杂任务的执行链路难以维护。
- 无法真正并行处理多个独立工作。
- 一个任务失败容易影响整个执行过程。

多 Agent 架构需要引入三个独立概念：

| 概念    | 生命周期    | 主要职责           |
| ----- | ------- | -------------- |
| Agent | 长期      | 身份、角色、记忆、能力    |
| Task  | 一次或多次执行 | 任务目标、状态、结果     |
| Run   | 单次执行过程  | 模型调用、工具调用、事件记录 |

不要把 Agent、Task、Run 合并成一个对象。

### 3.3 Java 领域模型

建议首先定义以下实体：

```
public record AgentDefinition(
        String agentId,
        String userId,
        String name,
        String role,
        String systemPrompt,
        List<String> skillIds,
        Map<String, Object> config
) {}

public record AgentTask(
        String taskId,
        String parentTaskId,
        String agentId,
        String conversationId,
        String goal,
        TaskPriority priority,
        Map<String, Object> context
) {}

public record AgentRun(
        String runId,
        String taskId,
        String agentId,
        RunStatus status,
        Instant startedAt
) {}
```

状态定义：

```
public enum TaskStatus {
    CREATED,
    QUEUED,
    RUNNING,
    WAITING_APPROVAL,
    WAITING_CHILDREN,
    RETRYING,
    SUCCEEDED,
    FAILED,
    CANCELLED,
    EXPIRED
}

public enum RunStatus {
    CREATED,
    RUNNING,
    WAITING_TOOL,
    WAITING_APPROVAL,
    COMPLETED,
    FAILED,
    CANCELLED
}
```

这里有个很重要的设计：Task 和 Run 的状态必须分离。

例如：

```
Task: RUNNING

  Run 1: COMPLETED
  Run 2: COMPLETED
  Run 3: WAITING_TOOL
```

一个 Task 可以有多个 Run，支持失败重试、恢复执行和重新规划。

### 3.4 Agent Runtime 接口

建议把 AgentScope 隔离在基础设施适配层，不让业务服务直接依赖 AgentScope 的具体类型。

```
public interface AgentRuntime {

    Mono<AgentRunResult> execute(
            AgentExecutionContext context
    );

    Flux<AgentRuntimeEvent> stream(
            AgentExecutionContext context
    );

    Mono<Void> cancel(String runId);

    Mono<Void> resume(
            String runId,
            AgentResumeCommand command
    );
}
```

上下文：

```
public record AgentExecutionContext(
        String userId,
        String botId,
        String taskId,
        String runId,
        String conversationId,
        String parentTaskId,
        String goal,
        Map<String, Object> metadata
) {}
```

事件：

```
public sealed interface AgentRuntimeEvent {

    record Thinking(String content)
            implements AgentRuntimeEvent {}

    record ToolStarted(String toolName)
            implements AgentRuntimeEvent {}

    record ToolCompleted(
            String toolName,
            Object result
    ) implements AgentRuntimeEvent {}

    record Delegated(String childTaskId)
            implements AgentRuntimeEvent {}

    record ApprovalRequired(String approvalId)
            implements AgentRuntimeEvent {}

    record Completed(Object result)
            implements AgentRuntimeEvent {}

    record Failed(String error)
            implements AgentRuntimeEvent {}
}
```

这样可以让 AgentScope、Spring AI 或未来其他 Agent Framework 共用同一套业务体系。

### 3.5 Agent 间协作协议

不要让 Agent 直接通过内存中的对象互相调用。

推荐采用任务消息协议：

```
public record AgentMessage(
        String messageId,
        String conversationId,
        String fromAgentId,
        String toAgentId,
        String taskId,
        String messageType,
        String content,
        Map<String, Object> metadata,
        Instant createdAt
) {}
```

例如：

```
{
  "messageId": "msg-001",
  "conversationId": "project-001",
  "fromAgentId": "chief-of-staff",
  "toAgentId": "research-agent",
  "taskId": "task-001",
  "messageType": "TASK_DELEGATION",
  "content": "研究竞品的功能和价格",
  "metadata": {
    "priority": "HIGH"
  }
}
```

消息通过 Event Bus 或持久化消息队列分发。

这带来三个好处：

- Agent 可以跨线程、跨 JVM、跨 Pod 协作。
- Agent 可以在失败后恢复。
- Agent 的执行过程可以完整审计。

## 四、Memory System：持久化记忆系统

我认为这是 Grok Bot 最值得深入研究的模块之一。

### 4.1 Bot 记忆不是 Conversation History

官方设计文章有一个重要区别：

- Tool 和 Skill 可以在账户级别共享。
- Memory 和 Routine 属于具体 Bot。
- 多个 Bot 可以通过 Group Chat 共享项目上下文。
- 不同 Bot 不应该无差别共享所有历史记忆。

[image](https://www.google.com/s2/favicons?domain=https://x.ai\&sz=32)

SpaceXSI+1

因此建议将记忆分成四层：

L1 · Working Memory

当前 Task、当前 Run、短期执行上下文

Redis / Runtime State

L2 · Episodic Memory

历史任务、成功经验、失败原因、用户纠正

MongoDB

L3 · Semantic Memory

长期知识、用户偏好、项目知识、实体关系

MongoDB + Vector Database

L4 · Artifact Memory

代码、文档、图片、报告、执行产物

KS3 / Object Storage

### 4.2 记忆数据模型

```
public record AgentMemory(
        String memoryId,
        String userId,
        String botId,
        String projectId,
        MemoryType type,
        String content,
        Map<String, Object> metadata,
        Double importance,
        Instant createdAt,
        Instant updatedAt
) {}

public enum MemoryType {
    PREFERENCE,
    FACT,
    EPISODE,
    EXPERIENCE,
    PROJECT_CONTEXT,
    PROCEDURE
}
```

建议 MongoDB 集合：

| Collection             | 内容             |
| ---------------------- | -------------- |
| `bot_profiles`         | Bot 身份、角色、系统配置 |
| `bot_memories`         | 长期记忆           |
| `bot_episodes`         | 历史任务经验         |
| `bot_projects`         | 项目知识           |
| `bot_memory_relations` | 记忆关联           |
| `bot_memory_jobs`      | 异步记忆提取任务       |

### 4.3 记忆检索流程

```
New User Message
       |
       v
Intent Analysis
       |
       v
Memory Retrieval
       |
       +---- Bot Profile
       |
       +---- User Preferences
       |
       +---- Related Episodes
       |
       +---- Project Knowledge
       |
       v
Context Ranking
       |
       v
Context Compression
       |
       v
Agent Execution
```

检索时不能简单把所有记忆都塞入 Prompt。

建议采用：

```
public interface MemoryService {

    Mono<List<AgentMemory>> recall(
            MemoryQuery query
    );

    Mono<Void> remember(
            MemoryWriteCommand command
    );

    Mono<Void> forgetByScope(
            MemoryScope scope
    );
}
```

特别注意：`remember()` 不应该阻塞 Agent 的主执行链路。

更好的方式：

```
Agent Execution
       |
       +---- SSE Event Stream
       |
       +---- Memory Write Event
                  |
                  v
             Event Queue
                  |
                  v
          Memory Extraction Worker
                  |
                  v
              MongoDB
                  |
                  v
             Vector Index
```

对于你此前遇到的 WebFlux/SSE 阻塞问题，这个设计尤其重要。

## 五、Computer / Sandbox：云端计算机

这是 Grok Bot 与传统 Agent Framework 最大的差异之一。

### 5.1 Computer 并不等于 Docker 容器

官方公开架构明确使用 Firecracker microVM，运行在 Cursor 托管的云端计算机上。当前公开文档也说明不支持用户自建的 On-premises 部署。

[image](https://www.google.com/s2/favicons?domain=https://docs.x.ai\&sz=32)

SpaceXSI Docs+1



其逻辑结构：

```
User
  |
  v
Computer Manager
  |
  v
Firecracker microVM
  |
  +---- Browser
  |
  +---- Filesystem
  |
  +---- Shell
  |
  +---- Desktop
  |
  +---- MCP Client
  |
  +---- Network Gateway
```

对于我们自己的 Java 平台，可以将 Sandbox 抽象为统一接口：

```
public interface SandboxRuntime {

    Mono<SandboxInstance> create(
            SandboxCreateRequest request
    );

    Mono<CommandResult> execute(
            String sandboxId,
            CommandRequest request
    );

    Mono<FileResult> readFile(
            String sandboxId,
            String path
    );

    Mono<Void> writeFile(
            String sandboxId,
            String path,
            byte[] content
    );

    Mono<BrowserSession> openBrowser(
            String sandboxId,
            BrowserRequest request
    );

    Mono<Void> stop(String sandboxId);

    Mono<Void> destroy(String sandboxId);
}
```

这里建议采用：

```
Agent Runtime
     |
     v
Tool Gateway
     |
     v
Sandbox Service
     |
     v
Sandbox Provider
     |
     +---- Firecracker
     +---- Kubernetes Sandbox
     +---- Remote Docker
     +---- Browser Service
```

不建议让 Agent 直接执行本机 Shell。

### 5.2 Sandbox 的生命周期

```
CREATED
   |
   v
PROVISIONING
   |
   v
READY
   |
   v
RUNNING
   |
   +------ PAUSED
   |          |
   |          v
   |        RUNNING
   |
   v
STOPPED
   |
   v
DESTROYED
```

必须特别考虑：

- Sandbox 重建后如何恢复文件。
- 浏览器 Session 如何安全持久化。
- 任务取消时如何终止子进程。
- 网络访问如何控制。
- 多个 Bot 共享环境时如何避免文件竞争。
- 用户凭证如何注入而不进入 LLM 上下文。

我的建议是把持久化文件、运行实例和凭证管理拆成三个服务。

### 5.3 Browser Use 与 Computer Use

不要把 Browser Use 和 Computer Use 混为一谈。

| 能力     | 技术实现                    |
| ------ | ----------------------- |
| 网页查询   | HTTP / Search           |
| 网页结构操作 | Playwright / CDP        |
| 浏览器截图  | Browser Screenshot      |
| 桌面操作   | Computer Use / VNC      |
| 键鼠控制   | Remote Desktop Protocol |
| 文件操作   | Sandbox Filesystem      |
| 终端执行   | Shell Gateway           |

优先使用结构化 API 和 DOM 操作，只有在没有可靠 API、需要真实 UI 操作时才使用 Computer Use。

## 六、Tool / Skill Runtime：工具和技能体系

### 6.1 官方 Skills 与 Routines 的区别

官方定义很清楚：

- Skill：可复用的任务执行方法。
- Routine：决定什么时候执行某个工作流。

一个典型流程：

```
用户手动完成任务
       |
       v
执行过程验证成功
       |
       v
提取执行步骤
       |
       v
生成 Skill
       |
       v
人工验证 Skill
       |
       v
创建 Routine
       |
       v
定时 / 事件触发
       |
       v
重新执行 Skill
```

官方还支持 Teach by Demonstration：用户演示一次浏览器操作，系统记录操作步骤，再生成 Skill 草稿。这个功能不能简单理解为录制鼠标点击，它还需要补充决策规则、异常处理和审批边界。

[image](https://www.google.com/s2/favicons?domain=https://docs.x.ai\&sz=32)

SpaceXSI Docs



### 6.2 Skill 数据结构

```
public record SkillDefinition(
        String skillId,
        String name,
        String description,
        String version,
        String instructions,
        List<String> requiredTools,
        Map<String, Object> inputSchema,
        Map<String, Object> outputSchema,
        Map<String, Object> safetyPolicy
) {}
```

建议 Skill 文件采用 Markdown + YAML：

```
---
name: weekly-account-health
description: Analyze customer account health
version: 1.0.0
required_tools:
  - crm.query
  - email.search
  - document.create
---

# Workflow

1. Read the account list.
2. Query customer activity.
3. Identify risk signals.
4. Generate a health report.
5. Save the report.

# Rules

- Never contact customers automatically.
- Do not fabricate missing information.
- Ask for approval before external actions.
```

### 6.3 Tool Registry

```
public interface ToolRegistry {

    Mono<Void> register(ToolDefinition definition);

    Mono<ToolDefinition> get(String toolId);

    Flux<ToolDefinition> list(ToolQuery query);

    Mono<Void> unregister(String toolId);
}
```

Tool 统一执行：

```
public interface ToolExecutor {

    String toolId();

    Mono<ToolExecutionResult> execute(
            ToolExecutionContext context,
            Map<String, Object> arguments
    );
}
```

工具运行必须经过统一的权限检查，不能由 Agent 任意调用。

## 七、Routine Engine：持续自动化执行引擎

Routine 是让 Agent 从被动响应走向主动工作的关键。

官方支持：

- 定时执行。
- Slack 消息触发。
- GitHub、Linear、Sentry、PagerDuty 等事件。
- Webhook。
- 其他 Bot 的任务委派。

[image](https://www.google.com/s2/favicons?domain=https://docs.x.ai\&sz=32)

SpaceXSI Docs+2

### 7.1 架构

```
              Routine Definition
                      |
                      v
                Trigger Engine
                      |
          +-----------+-----------+
          |           |           |
          v           v           v
       CRON       WEBHOOK       EVENT
          |           |           |
          +-----------+-----------+
                      |
                      v
                Routine Runner
                      |
                      v
                  Task Queue
                      |
                      v
                 Agent Runtime
                      |
                      v
                  Artifacts
```

### 7.2 Routine 数据模型

```
public record RoutineDefinition(
        String routineId,
        String botId,
        String name,
        String skillId,
        TriggerType triggerType,
        String triggerExpression,
        Map<String, Object> input,
        boolean enabled,
        ApprovalPolicy approvalPolicy
) {}

public enum TriggerType {
    CRON,
    WEBHOOK,
    EVENT,
    INTERVAL
}
```

### 7.3 核心接口

```
public interface RoutineScheduler {

    Mono<Void> schedule(
            RoutineDefinition routine
    );

    Mono<Void> pause(String routineId);

    Mono<Void> resume(String routineId);

    Mono<Void> delete(String routineId);
}
```

关键要求：

- 定时任务不能只保存在 JVM 内存中。
- 多 Pod 环境需要分布式调度。
- 触发事件需要幂等。
- 任务需要重试和超时控制。
- 任务执行记录必须持久化。
- 时区必须属于 Routine 的配置。

对于你的技术栈，建议采用 MongoDB 保存定义、Redis 保存调度状态，或者使用独立的持久化调度系统。

## 八、Security / Approval：安全和人工审批

这是生产级 Agent 平台不能忽略的部分。

Grok Bot 官方披露了一个很有价值的机制：Auto Review。

它不是普通的 Prompt 约束，而是一个独立的模型评估层，在执行高风险操作之前进行检查。

它覆盖 Shell 命令、应用调用、Computer Use、自动化修改和 Agent 委派等操作。

[image](https://www.google.com/s2/favicons?domain=https://docs.x.ai\&sz=32)

SpaceXSI Docs+1



### 8.1 执行前审批流程

```
Agent
  |
  v
Tool Call
  |
  v
Policy Engine
  |
  v
Auto Review
  |
  +---- SAFE ----------> Execute
  |
  +---- NEED_APPROVAL -> Pending
  |                         |
  |                         v
  |                    Human Review
  |                         |
  |                    +----+----+
  |                    |         |
  |                  APPROVE    DENY
  |                    |         |
  |                    v         v
  |                 Execute    Reject
  |
  +---- DENY ----------> Reject
```

### 8.2 审批模型

```
public record ApprovalRequest(
        String approvalId,
        String userId,
        String botId,
        String taskId,
        String runId,
        String toolId,
        Map<String, Object> arguments,
        String reason,
        Instant expiresAt
) {}

public enum ApprovalDecision {
    ALLOW_ONCE,
    ALLOW_ALWAYS,
    DENY
}
```

接口：

```
public interface ApprovalService {

    Mono<ApprovalRequest> request(
            ApprovalRequest command
    );

    Mono<Void> decide(
            String approvalId,
            ApprovalDecision decision
    );

    Mono<ApprovalRequest> get(
            String approvalId
    );
}
```

注意一个关键点：`ALLOW_ALWAYS` 不能简单理解成永远放行，应该创建一条具有明确范围的授权规则。

例如：

```
允许：
git status
在：
/workspace/project-a
有效期：
7 天
```

不能因为用户批准了一次 `git status`，就允许任意 Shell 命令。

### 8.3 Prompt Injection 防护

Grok Bot 官方文档特别指出：网页、邮件和命令输出都可能包含恶意指令。

因此必须区分：

- 用户直接授权的指令。
- 外部系统返回的数据。
- Agent 自己生成的建议。
- 实际执行的操作。

并且 Auto Review 不能替代真正的权限隔离。网络策略、用户隔离和逐操作审批仍然必须存在。

[image](https://www.google.com/s2/favicons?domain=https://docs.x.ai\&sz=32)

SpaceXSI Docs+1



# 九、整体技术架构：Java 21 + Spring Boot 3 复刻方案

前面还原了产品的六个核心子系统。现在将它们转化成可以实际开发的工程。

这里我建议采用你之前确定的方向：

- 全新项目，不基于旧的 `ProcessOnHarnessPlatform` 改造。
- 模块化单体起步。
- 不采用多模块 Maven 项目。
- 持久化基础设施独立封装。
- 第一阶段单机可运行，第二阶段支持多任务并行，第三阶段支持多 Pod。
- Agent Runtime 和 Task Runtime 严格分离。
- 所有长耗时操作都不能阻塞 WebFlux Event Loop。

## 9.1 技术选型

| 层级             | 技术                            | 用途          |
| -------------- | ----------------------------- | ----------- |
| Runtime        | Java 21                       | 主运行环境       |
| Application    | Spring Boot 3.x               | 应用框架        |
| Reactive       | WebFlux + Reactor Netty       | API、SSE     |
| Agent          | AgentScope Java 2.0.4         | Agent 执行    |
| LLM            | Spring AI / OpenAI Compatible | 模型适配        |
| Database       | MongoDB Reactive              | 业务持久化       |
| Cache          | Redisson                      | 缓存、分布式锁     |
| Event          | Redis Streams / 消息队列          | 任务和事件分发     |
| Vector         | Milvus                        | 长期记忆检索      |
| Object Storage | KS3                           | Artifact、文件 |
| Sandbox        | Firecracker / Remote Sandbox  | 隔离执行        |
| Browser        | Playwright + CDP              | 浏览器自动化      |
| MCP            | MCP Client                    | 外部工具集成      |
| Scheduler      | 持久化调度器                        | Routine     |
| Observability  | Micrometer + OpenTelemetry    | 链路监控        |

其中 AgentScope 负责 Agent 的认知和工具执行，不负责替代整个平台的任务调度、持久化、Sandbox 和权限系统。

## 9.2 工程目录结构

建议使用单 Maven 项目、Package 模块化。

```

grokbot-platform/
├── pom.xml
├── src/main/java/com/example/grokbot/
│
├── GrokBotApplication.java
│
├── interfaces/
│   ├── http/
│   │   ├── BotController.java
│   │   ├── ChatController.java
│   │   ├── TaskController.java
│   │   ├── RoutineController.java
│   │   └── ApprovalController.java
│   ├── sse/
│   │   ├── AgentEventStream.java
│   │   └── SseEventPublisher.java
│   └── dto/
│
├── bot/
│   ├── domain/
│   ├── application/
│   ├── repository/
│   └── service/
│
├── chat/
│   ├── domain/
│   ├── application/
│   └── service/
│
├── agent/
│   ├── domain/
│   ├── runtime/
│   │   ├── AgentRuntime.java
│   │   ├── AgentScopeRuntime.java
│   │   └── AgentExecutionContext.java
│   ├── orchestrator/
│   ├── collaboration/
│   ├── middleware/
│   └── factory/
│
├── task/
│   ├── domain/
│   ├── dispatcher/
│   ├── scheduler/
│   ├── executor/
│   ├── recovery/
│   └── repository/
│
├── memory/
│   ├── domain/
│   ├── recall/
│   ├── extraction/
│   ├── embedding/
│   ├── repository/
│   └── service/
│
├── skill/
│   ├── domain/
│   ├── loader/
│   ├── registry/
│   ├── parser/
│   └── executor/
│
├── routine/
│   ├── domain/
│   ├── trigger/
│   ├── scheduler/
│   ├── runner/
│   └── repository/
│
├── tool/
│   ├── domain/
│   ├── registry/
│   ├── executor/
│   ├── mcp/
│   ├── browser/
│   └── shell/
│
├── sandbox/
│   ├── domain/
│   ├── runtime/
│   ├── provider/
│   ├── filesystem/
│   └── network/
│
├── approval/
│   ├── domain/
│   ├── policy/
│   ├── review/
│   └── service/
│
├── artifact/
│   ├── domain/
│   ├── service/
│   └── storage/
│
├── infrastructure/
│   ├── mongodb/
│   ├── redis/
│   ├── vector/
│   ├── ks3/
│   ├── messaging/
│   ├── model/
│   ├── security/
│   └── observability/
│
└── common/
    ├── exception/
    ├── event/
    ├── enums/
    └── util/

```

这个结构有一个重要特点：`agent`、`task`、`memory`、`sandbox` 是相互独立的业务模块，不允许通过直接访问对方的 Repository 实现耦合。

模块之间通过 Application Interface 和 Domain Event 协作。

## 9.3 核心执行链路

这是整个平台最重要的一段代码逻辑。

用户发起任务：

```
POST /v1/bots/{botId}/tasks
```

执行链路：

Event StreamApprovalSandboxWorker AgentMemoryBrain AgentTask RuntimeAPI GatewayUserEvent StreamApprovalSandboxWorker AgentMemoryBrain AgentTask RuntimeAPI GatewayUser#chatgpt-mermaid-\_r_2e8\_{font-family:-apple-system-body,ui-sans-serif,-apple-system,system-ui,"Segoe UI",Helvetica,"Apple Color Emoji",Arial,sans-serif,"Segoe UI Emoji","Segoe UI Symbol";font-size:16px;fill:rgb(13, 13, 13);}@keyframes edge-animation-frame{from{stroke-dashoffset:0;}}@keyframes dash{to{stroke-dashoffset:0;}}#chatgpt-mermaid-\_r_2e8\_ .edge-animation-slow{stroke-dasharray:9,5!important;stroke-dashoffset:900;animation:dash 50s linear infinite;stroke-linecap:round;}#chatgpt-mermaid-\_r_2e8\_ .edge-animation-fast{stroke-dasharray:9,5!important;stroke-dashoffset:900;animation:dash 20s linear infinite;stroke-linecap:round;}#chatgpt-mermaid-\_r_2e8\_ .error-icon{fill:rgb(243, 243, 243);}#chatgpt-mermaid-\_r_2e8\_ .error-text{fill:rgb(13, 13, 13);stroke:rgb(13, 13, 13);}#chatgpt-mermaid-\_r_2e8\_ .edge-thickness-normal{stroke-width:1px;}#chatgpt-mermaid-\_r_2e8\_ .edge-thickness-thick{stroke-width:3.5px;}#chatgpt-mermaid-\_r_2e8\_ .edge-pattern-solid{stroke-dasharray:0;}#chatgpt-mermaid-\_r_2e8\_ .edge-thickness-invisible{stroke-width:0;fill:none;}#chatgpt-mermaid-\_r_2e8\_ .edge-pattern-dashed{stroke-dasharray:3;}#chatgpt-mermaid-\_r_2e8\_ .edge-pattern-dotted{stroke-dasharray:2;}#chatgpt-mermaid-\_r_2e8\_ .marker{fill:rgb(143, 143, 143);stroke:rgb(143, 143, 143);}#chatgpt-mermaid-\_r_2e8\_ .marker.cross{stroke:rgb(143, 143, 143);}#chatgpt-mermaid-\_r_2e8\_ svg{font-family:-apple-system-body,ui-sans-serif,-apple-system,system-ui,"Segoe UI",Helvetica,"Apple Color Emoji",Arial,sans-serif,"Segoe UI Emoji","Segoe UI Symbol";font-size:16px;}#chatgpt-mermaid-\_r_2e8\_ p{margin:0;}#chatgpt-mermaid-\_r_2e8\_ .actor{stroke:rgb(83, 154, 248);fill:rgb(222, 234, 251);stroke-width:1;}#chatgpt-mermaid-\_r_2e8\_ rect.actor.outer-path[data-look="neo"]{filter:drop-shadow( 1px 2px 2px rgba(185,185,185,1));}#cha... (line truncated to 2000 chars)

### 9.4 Task Dispatcher 核心实现

建议任务调度器不直接依赖 AgentScope。

```
public interface TaskDispatcher {

    Mono<Void> dispatch(String taskId);

    Mono<Void> retry(String taskId);

    Mono<Void> cancel(String taskId);
}
```

执行服务：

```
@Service
@RequiredArgsConstructor
public class TaskDispatchService implements TaskDispatcher {

    private final TaskRepository taskRepository;
    private final AgentRuntime agentRuntime;
    private final TaskEventPublisher eventPublisher;

    @Override
    public Mono<Void> dispatch(String taskId) {

        return taskRepository.findById(taskId)
                .switchIfEmpty(Mono.error(
                        new IllegalArgumentException(
                                "Task not found: " + taskId
                        )
                ))
                .flatMap(task ->
                        taskRepository.markRunning(taskId)
                                .thenReturn(task)
                )
                .flatMap(task -> {

                    AgentExecutionContext context =
                            task.toExecutionContext();

                    return agentRuntime.stream(context)
                            .concatMap(event ->
                                    eventPublisher.publish(
                                            taskId, event
                                    )
                            )
                            .then();
                })
                .onErrorResume(error ->
                        taskRepository.markFailed(
                                taskId,
                                error.getMessage()
                        )
                );
    }

    @Override
    public Mono<Void> retry(String taskId) {
        return taskRepository.prepareRetry(taskId)
                .then(dispatch(taskId));
    }

    @Override
    public Mono<Void> cancel(String taskId) {
        return taskRepository.cancel(taskId);
    }
}
```

这只是执行链路骨架，生产版本还必须补充：

- CAS 状态转换，避免重复执行。
- Run 创建和生命周期记录。
- 租约与超时。
- Worker 心跳。
- 任务取消传播。
- 最大重试次数及退避。
- 子任务完成条件。
- 失败后的检查点恢复。
- Outbox 事件投递。

尤其是 `markRunning()`，必须采用数据库条件更新，而不是先查询再无条件写入。

例如：

```
Mono<Boolean> markRunning(String taskId);
```

底层条件：

```
{
  "_id": "task-001",
  "status": "QUEUED"
}
```

只有成功更新一个文档的 Worker 才获得该任务的执行权。

## 9.5 SSE 实时事件架构

结合你现有 WebFlux 经验，我建议不要让 Agent 直接持有 HTTP Response。

应该采用：

```
Agent Runtime
      |
      v
Event Publisher
      |
      v
Persistent Event Store
      |
      v
Event Dispatcher
      |
      v
SSE Gateway
      |
      v
Frontend
```

事件结构：

```
public record PlatformEvent(
        String eventId,
        String taskId,
        String runId,
        String agentId,
        String parentAgentId,
        String eventType,
        Object payload,
        Instant timestamp
) {}
```

事件类型：

```
public enum PlatformEventType {
    TASK_CREATED,
    TASK_STARTED,
    AGENT_THINKING,
    AGENT_DELEGATED,
    TOOL_STARTED,
    TOOL_COMPLETED,
    APPROVAL_REQUIRED,
    APPROVAL_COMPLETED,
    ARTIFACT_CREATED,
    TASK_COMPLETED,
    TASK_FAILED
}
```

前端接口：

```
@GetMapping(
    value = "/v1/tasks/{taskId}/events",
    produces = MediaType.TEXT_EVENT_STREAM_VALUE
)
public Flux<ServerSentEvent<PlatformEvent>> events(
        @PathVariable String taskId
) {
    return eventService.stream(taskId)
            .map(event ->
                    ServerSentEvent.<PlatformEvent>builder()
                            .id(event.eventId())
                            .event(event.eventType())
                            .data(event)
                            .build()
            );
}
```

注意：生产实现应当支持 `Last-Event-ID` 断线续传，历史事件与实时事件需要通过游标衔接，避免切换时丢事件。

# 十、数据库设计与数据归属

建议先确定数据边界，再写 Repository。

| 集合                  | 归属            | 用途       |
| ------------------- | ------------- | -------- |
| `users`             | Platform      | 用户       |
| `bots`              | Bot           | Bot 身份   |
| `bot_chats`         | Chat          | 会话       |
| `chat_messages`     | Chat          | 消息       |
| `agent_tasks`       | Task          | 任务       |
| `agent_runs`        | Agent         | 执行记录     |
| `agent_messages`    | Collaboration | Agent 通信 |
| `bot_memories`      | Memory        | 长期记忆     |
| `memory_jobs`       | Memory        | 异步记忆任务   |
| `skills`            | Skill         | 技能定义     |
| `routines`          | Routine       | 自动化定义    |
| `routine_runs`      | Routine       | 自动化执行    |
| `tool_definitions`  | Tool          | 工具定义     |
| `approvals`         | Approval      | 人工审批     |
| `artifacts`         | Artifact      | 产物元数据    |
| `platform_events`   | Event         | 事件日志     |
| `sandbox_instances` | Sandbox       | 环境实例     |

建议所有业务集合至少具备：

```
public interface BaseDocument {

    String getId();

    String getUserId();

    Instant getCreatedAt();

    Instant getUpdatedAt();
}
```

多租户隔离必须在 Repository 查询层强制执行，不能仅依赖 Prompt 中的用户身份。

# 十一、最容易被忽略的三个架构问题

这三个问题决定平台最终能否稳定上线。

## 11.1 Agent 生命周期不等于 JVM 生命周期

不能将 Agent 实例长期保存在：

```
Map<String, HarnessAgent>
```

这种内存 Map 中，再假设它永远存在。

Pod 重启、任务迁移、版本升级都会破坏这种假设。

建议：

```
Agent Definition
       |
       v
Agent Factory
       |
       v
Agent Runtime Instance
       |
       v
Persistent Run State
```

Agent 实例可以重建，Task 和 Run 状态必须可恢复。

## 11.2 记忆提取不能阻塞 SSE

不要在每次模型调用后同步执行：

```
模型响应
  -> 总结历史
  -> 向量化
  -> 写入向量数据库
  -> 返回 SSE
```

建议：

```
模型响应
  |
  +----> SSE 立即推送
  |
  +----> Memory Event
             |
             v
         Async Worker
             |
             v
       Extract / Embed
             |
             v
          Persist
```

还要特别注意：任务执行状态、待审批动作和未完成的工具调用不能被普通的历史消息压缩机制丢弃。

## 11.3 Task 恢复不等于重新执行 Prompt

例如：

```
Task 001
  |
  +-- Run 001
        |
        +-- Tool A: Completed
        |
        +-- Tool B: Completed
        |
        +-- Tool C: Failed
```

恢复时应该从 Tool C 对应的检查点开始，而不是重新执行 A、B。

对于存在外部副作用的操作，还必须使用幂等键或外部操作状态核验，防止重复发送邮件、重复扣款、重复创建资源。

# 十二、Grok Bot 与我们的复刻架构差异

这里做一次最终对照，避免把产品能力和我们的技术实现混淆。

| 能力            | Grok Bot 公开设计           | Java 复刻方案                    |
| ------------- | ----------------------- | ---------------------------- |
| Bot Identity  | 持久化 Bot                 | MongoDB Bot Profile          |
| Agent Runtime | 持久化 Agent               | AgentScope Runtime Adapter   |
| Multi-Agent   | Bot 间委派与协作              | Brain + Worker               |
| Task Runtime  | 持续任务执行                  | Task Dispatcher              |
| Memory        | Bot 独立记忆                | Mongo + Milvus               |
| Skills        | 可复用技能                   | Markdown + YAML              |
| Routines      | 定时、事件触发                 | Routine Engine               |
| Computer      | Cursor Cloud Computer   | Remote Sandbox               |
| Isolation     | Firecracker microVM     | Sandbox Provider             |
| Browser       | 浏览器自动化                  | Playwright + CDP             |
| Tools         | App / API / MCP / Shell | Tool Registry                |
| Approval      | Auto Review             | Policy + Review Model + HITL |
| Artifacts     | 持久化工作成果                 | KS3 + MongoDB                |
| Events        | 实时工作状态                  | Event Bus + SSE              |

## 十三、建议分三个阶段实现

1. 第一阶段：模块化单体

   优先实施
   - Bot Management
   - Chat Management
   - Agent Runtime
   - Task Runtime
   - Brain + Worker
   - Memory
   - Skills
   - SSE
   - MongoDB + Redis
   目标：一个 Pod 内完整运行，能够创建 Bot、执行任务、多 Agent 协作、断线恢复。
2. 第二阶段：多任务并行
   - Task Queue
   - Routine Engine
   - MCP Runtime
   - Sandbox Service
   - Browser Use
   - Approval Engine
   - Artifact Service
   目标：多个 Bot 并行执行，任务异步运行，支持定时触发和人工审批。
3. 第三阶段：多 Pod 生产部署
   - Distributed Task Scheduler
   - Worker Cluster
   - Sandbox Cluster
   - Distributed Event Stream
   - Memory Worker
   - Task Recovery
   - Observability
   - Security Audit
   目标：任务跨 Pod 调度、故障恢复、水平扩展和租户隔离。

## 十四、源码级研究还需要进一步确认的事项

目前公开资料足以还原产品领域模型、云端计算机边界、安全策略和工作流程，但不能据此断言 xAI 内部使用了什么具体数据库、消息队列、Agent 调度算法或 Prompt。

我建议后续对以下几个问题进行独立源码级设计：

| 优先级 | 研究对象            | 需要解决的问题                     |
| --- | --------------- | --------------------------- |
| P0  | Agent Runtime   | AgentScope 2.0.4 如何封装、重建和恢复 |
| P0  | Task Runtime    | 多任务调度、并行、暂停、恢复              |
| P0  | Brain Agent     | 如何规划和动态创建 Worker            |
| P0  | Tool Runtime    | 工具权限、执行隔离、结果回传              |
| P1  | Memory Engine   | 记忆提取、召回、更新、压缩               |
| P1  | Sandbox         | 远程命令、文件、浏览器、桌面              |
| P1  | Routine Engine  | CRON、Webhook、事件触发           |
| P1  | Approval Engine | 操作风险评估和 HITL                |
| P2  | Collaboration   | Agent 间消息、群聊和上下文共享          |
| P2  | Artifact        | 文件产物和版本管理                   |

官方研究资料：

1. [Introducing Grok Bot：产品设计与使用案例](https://x.ai/news/introducing-grok-bot?_bhlid=a209b7359791d87925e0e791c735d37b4f98fa75\&utm_source=chatgpt.com)
2. [Designing Grok Bot for a world of persistent agents：持久化 Agent 的产品架构](https://x.ai/news/designing-grok-bot?utm_source=chatgpt.com)
3. [Grok Bot for Teams：运行环境和企业架构](https://docs.x.ai/grok-bot/teams-and-enterprises?trk=article-ssr-frontend-pulse_little-text-block\&utm_source=chatgpt.com)
4. [Use the computer and apps：云端计算机](https://docs.x.ai/grok-bot/computer-and-apps?trk=article-ssr-frontend-pulse_little-text-block\&utm_source=chatgpt.com)
5. [Skills and routines：技能与自动化](https://docs.x.ai/grok-bot/skills-routines-and-automations?trk=article-ssr-frontend-pulse_little-text-block\&utm_source=chatgpt.com)
6. [Approvals, security, and privacy：安全与审批](https://docs.x.ai/grok-bot/approvals-security-and-privacy?utm_source=chatgpt.com)

# 十五、我建议下一步先攻克 Agent Runtime + Task Runtime

这是整个系统最核心的基础设施。

我不建议现在就从 Memory、Browser 或 Sandbox 开始，因为这些都是执行能力的扩展。首先应该解决 Agent 如何被创建、任务如何分配、执行如何持久化、异常如何恢复。

我建议下一轮直接进入以下实现：

## 第一份源码级交付：Agent Runtime + Task Runtime

最高优先级

技术环境

- Java 21
- Spring Boot 3.5.x
- Spring WebFlux
- AgentScope Java 2.0.4
- MongoDB Reactive
- Redisson 3.52.0

完整交付内容

1. Maven `pom.xml` 和基础配置。
2. Bot、Agent、Task、Run 全部领域模型。
3. AgentScope 2.0.4 Runtime 封装。
4. Brain Agent + Worker Agent 实现。
5. 动态 Agent 创建和任务委派。
6. Task Dispatcher 和并行执行器。
7. Redis 分布式任务协调。
8. MongoDB 持久化与检查点恢复。
9. SSE 实时事件推送。
10. 完整 REST API、异常处理和测试代码。

我认为最重要的架构决策是：

> HarnessAgent 是执行主体，Task Runtime 是任务管理中心，Sandbox 是执行环境，Memory 是长期知识系统。四者必须解耦。

先把这四个边界设计正确，后续再增加 Skills、Routines、MCP、Computer Use，就不会陷入不断修改底层架构的困境。


---

## 实现入口

本仓库已基于本文档完成实现，见 [IMPLEMENTATION.md](./IMPLEMENTATION.md)：

- [架构实现说明](docs/ARCHITECTURE.md)
- [REST / SSE API](docs/API.md)
- [运行与运维手册](docs/OPERATIONS.md)
- [Agent Runtime 双框架适配（AgentScope 2.0.4 / Spring AI 2.0.2）](docs/AGENT-RUNTIME.md)

模型默认使用 **DeepSeek**（`deepseek-chat`），API Key 默认读取环境变量 `DEEPSEEK_API_KEY`；未配置时自动降级为确定性离线模型。启动后访问 **http://localhost:8080/** 使用内置的联调 & 测试控制台（10 个内置交付物 Bot：HTML / Markdown / 思维导图 / 系统架构图 / draw.io / Excalidraw / Mermaid / Open Design / SVG / PPTX；支持未选 Bot 时自动路由、系统架构图 SVG/draw.io 导出、Markdown ↔ 思维导图 ↔ PowerPoint 本地互转、PPT 模板/主题/图标/配图设计、领域感知的丰富内容生成（7–9 章节 / 26 节点架构 / 70+ Excalidraw 元素）、覆盖任务派发/步骤/推理/文本/工具/Skill/交付物校验的全局事件流，以及多 Bot 并行/串行协作后汇总生成最终交付物）。

快速开始：

```bash
mvn test                        # 离线运行全部单元 + 端到端测试
mvn -DskipTests package
java -jar target/grokbot-platform-1.0.0-SNAPSHOT.jar
```