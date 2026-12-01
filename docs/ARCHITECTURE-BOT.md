# 系统架构图 Bot：可编辑的专业架构图

新增内置 **系统架构图 Bot**（format=architecture，role=deliverable-architecture），参考 C4 / Structurizr / D2 / PlantUML / draw.io / Excalidraw 等开源架构表达方式，输出可编辑的规范 JSON，并在平台内渲染为专业 SVG、导出为可继续编辑的 draw.io。

![系统架构图预览](screenshots/console-architecture-preview.png)

## 1. 能力

- **分层架构**：客户端 → 接入层 → 服务层 → 数据层 → 平台与可观测；可增加安全、外部系统、云区域。
- **C4 视角**：业务 / 应用 / 数据 / 部署架构任选其一，避免不同粒度混杂。
- **专业视觉**：5 套主题（blueprint/slate/teal/warm/dark）、区域容器、语义色、组件类型徽标、协议标签、图例。
- **自动布局**：分组列/行布局，按拓扑做重心排序减少连线交叉；支持 manual 手动坐标。
- **可编辑**：控制台 JSON 编辑、AI 对话编辑、新增 `deliverable-edit-architecture` 技能。
- **可移植**：转换为 draw.io（继续拖拽排版）或 SVG（直接放入文档/网页）。

## 2. 数据模型

~~~json
{
  "type": "architecture",
  "version": "1.0",
  "title": "AI 客服系统架构",
  "description": "面向中小企业的智能客服平台",
  "style": {"theme": "blueprint", "layout": "layered", "direction": "LR", "showLegend": true},
  "groups": [
    {"id": "client", "title": "客户端", "kind": "zone", "tone": "blue"},
    {"id": "edge", "title": "接入层", "kind": "zone", "tone": "violet"},
    {"id": "service", "title": "服务层", "kind": "zone", "tone": "teal"},
    {"id": "data", "title": "数据层", "kind": "zone", "tone": "amber"},
    {"id": "platform", "title": "平台与可观测", "kind": "zone", "tone": "slate"}
  ],
  "nodes": [
    {"id": "web", "title": "Web 控制台", "subtitle": "运营与租户入口",
     "group": "client", "kind": "client", "tech": "React"},
    {"id": "gateway", "title": "API 网关", "subtitle": "鉴权 / 限流 / 路由",
     "group": "edge", "kind": "gateway", "tech": "Kong"},
    {"id": "chat", "title": "会话服务", "subtitle": "多轮对话与工单",
     "group": "service", "kind": "service", "tech": "Spring Boot"},
    {"id": "db", "title": "PostgreSQL", "subtitle": "业务与会话数据",
     "group": "data", "kind": "database", "tech": "主从 + 备份"}
  ],
  "edges": [
    {"id": "e1", "from": "web", "to": "gateway", "label": "HTTPS",
     "kind": "sync", "protocol": "HTTPS"},
    {"id": "e2", "from": "gateway", "to": "chat", "label": "REST",
     "kind": "sync", "protocol": "HTTP"},
    {"id": "e3", "from": "chat", "to": "db", "label": "读写",
     "kind": "data", "protocol": "SQL"}
  ]
}
~~~

### 字段

| 字段 | 说明 |
| --- | --- |
| style.theme | blueprint / slate / teal / warm / dark |
| style.layout | layered（自动）或 manual（节点 x/y 生效） |
| style.direction | LR 左右分层，TB 上下分层 |
| style.showLegend | 是否显示底部图例 |
| groups[].id/title | 区域 id 与标题 |
| nodes[].group | 所属区域 |
| nodes[].kind | 组件语义，决定颜色与徽标 |
| nodes[].tech | 技术栈 / 实现说明 |
| nodes[].x/y | 可选，手动布局坐标 |
| edges[].kind | sync / async / data，决定线型与颜色 |
| edges[].label | 协议或动作，例如 HTTPS / REST / SQL / 事件 |

支持 kind：client/browser/mobile/user/cdn/gateway/service/agent/llm/database/cache/queue/storage/security/observability/platform/external/cloud。

## 3. 生成方式

~~~bash
curl -X POST http://localhost:8080/v1/deliverables \
  -H 'Content-Type: application/json' -H 'X-User-Id: demo-user' \
  -d '{
    "format": "architecture",
    "title": "AI 客服系统架构",
    "prompt": "画一个 AI 客服系统的微服务架构，包含客户端、API 网关、会话服务、PostgreSQL、Redis 与可观测平台"
  }'
~~~

或在控制台选择「系统架构图 Bot」，输入业务目标。路由关键词：系统架构图、微服务架构、云原生架构、技术架构、部署架构、架构蓝图、C4 model、architecture diagram。

离线确定性模式会生成一份参考架构（客户端/接入/服务/数据/平台），保证没有模型时也能得到可用的架构图。

## 4. 编辑

### 4.1 控制台

预览弹窗 → 编辑 JSON / AI 编辑。校验会检查 type、nodes、边引用与 group 引用。

### 4.2 AI 编辑

POST /v1/artifacts/{artifactId}/ai-edits，指令例如：

- “在服务层增加「知识检索服务」，调用 PostgreSQL 和 Redis。”
- “把接入层的 CDN 去掉，保留 API 网关和 WAF。”
- “主题改成 dark，其他不变。”

### 4.3 手动坐标

设置 style.layout=manual 并给节点增加 x / y，渲染器会使用绝对坐标并按成员节点自动计算区域边界。适合评审后的精修版。

## 5. 导出与转换

| 源 | 目标 | 说明 |
| --- | --- | --- |
| architecture | draw.io | 生成可编辑 mxfile：区域为 swimlane 容器，节点/边可继续拖拽 |
| architecture | svg | 生成独立 SVG，可直接插入文档、网页或汇报材料 |

~~~bash
curl -X POST http://localhost:8080/v1/artifacts/art_xxx/conversions \
  -H 'Content-Type: application/json' -d '{"targetFormat":"drawio"}'

curl -X POST http://localhost:8080/v1/artifacts/art_xxx/conversions \
  -H 'Content-Type: application/json' -d '{"targetFormat":"svg"}'
~~~

## 6. 与开源 MCP / Skill 的集成

平台规范 JSON 是可编辑中间表示。常见集成方式：

1. **D2 / PlantUML / C4-PlantUML**：通过第三方 MCP 或本地 CLI 生成/修改源码，再映射为本 JSON；或把 JSON 导出为 draw.io/SVG 后交给这些工具继续加工。
2. **Structurizr / C4**：用 Structurizr DSL 维护模型，技能将 Context/Container 导出为 groups/nodes/edges。
3. **draw.io / Excalidraw MCP**：把生成的 draw.io 交给 MCP 做自动排版、图标替换、导出 PNG。
4. **Mermaid architecture-beta**：需要文档内嵌时，可由技能输出 Mermaid，同时保留本 JSON 作为可编辑源。
5. **Kroki / 渲染服务**：作为可选的 SVG/PNG 渲染后端，平台内置渲染器保证离线可用。

MCP 服务器通过 grokbot.tool.mcp.servers 配置（stdio/SSE），工具自动注册为 mcp.<server>.<tool>；技能只需按本 schema 生成/修改 JSON，平台负责校验、预览与导出。

## 7. 测试

- ArchitectureDocumentTest：解析、布局、SVG、draw.io、默认参考架构、手动坐标。
- DeliverableConversionEngineTest：architecture → drawio / svg。
- DeliverableFormatSupportTest：架构 JSON 校验。
- DeliverableIntegrationTest#generatesAndConvertsArchitectureDiagram：API 生成与双格式转换。
- DefaultBotRouterTest#routesArchitectureByKeywords：架构关键词路由。
