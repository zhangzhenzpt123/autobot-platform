# 思维导图（脑图）Bot 与格式互转

## 1. 能力概览

新增内置 **思维导图 Bot**（`format=mindmap`，role `deliverable-mindmap`），参考 XMind 的信息组织方式：

- 一个中心主题 + 3–7 个一级分支，最多 4 层；
- 主题备注（note）、标签（labels）、标记（markers：`priority-1/2/3`、`star`、`flag`、`question`）；
- 分支折叠状态（`collapsed`）；
- 跨主题关联线（`relationships`）；
- 主题色板、背景色与连线颜色；
- 输出 `.mindmap.json` 交付物，控制台本地渲染左右平衡 SVG 脑图。

同时兼容 **XMind 导出的 `content.json`**（sheet 数组 / `rootTopic` 结构）：把 XMind 文件里的 content.json 作为输入时，平台会识别中心主题、备注、标签、标记和 `children.attached` 子主题。

## 2. 数据格式

```json
{
  "type": "mindmap",
  "version": "1.0",
  "title": "产品规划",
  "layout": "balanced",
  "theme": {
    "id": "autobot",
    "background": "#f8fafc",
    "line": "#94a3b8",
    "palette": ["#2563eb", "#0f766e", "#7c3aed", "#db2777", "#ea580c"]
  },
  "root": {
    "id": "root",
    "title": "AI 客服",
    "note": "面向中小企业的智能客服产品",
    "labels": [],
    "markers": ["star"],
    "children": [
      {
        "id": "b1",
        "title": "市场",
        "note": "客户最关心响应时效",
        "labels": ["重点"],
        "markers": ["priority-1"],
        "children": [
          {"id": "b1-1", "title": "响应时效", "children": []}
        ]
      }
    ]
  },
  "relationships": [
    {"from": "b1", "to": "b1-1", "label": "重点依赖"}
  ]
}
```

字段说明：

| 字段 | 必填 | 说明 |
| --- | --- | --- |
| type / version | 是 | 固定 `mindmap` / `1.0` |
| title | 是 | 导图标题，用于文件名与预览标题 |
| layout | 否 | `balanced`（默认，左右平衡） |
| theme | 否 | background / line / palette，palette 最多 7 色 |
| root | 是 | 唯一中心主题 |
| note | 否 | 主题备注（纯文本） |
| labels | 否 | 标签数组 |
| markers | 否 | 标记数组 |
| collapsed | 否 | 是否默认折叠该分支 |
| relationships | 否 | `from/to/label`，from/to 使用 topic id |

## 3. 使用方式

方式一：直接生成交付物：

```bash
curl -X POST http://localhost:8080/v1/deliverables \
  -H 'Content-Type: application/json' -H 'X-User-Id: demo-user' \
  -d '{"format":"mindmap","title":"发布计划","content":"# 发布计划\n## 功能\n- 导出\n- 权限\n## 风险\n- 数据迁移"}'
```

方式二：在控制台选择「思维导图 Bot」，输入主题，由模型生成完整脑图；或在任意 Markdown 交付物预览中点击「格式转换」→「思维导图」。

路由关键词：`思维导图`、`脑图`、`mindmap`、`mind map`、`xmind`、`心智图`、`概念图`、`知识树`。

## 4. 格式互转

| 源 | 目标 | 实现 |
| --- | --- | --- |
| Markdown | 思维导图 | 解析标题层级、列表缩进与引用备注，生成树；无需 LLM |
| 思维导图 | Markdown | 中心主题 → `#`，一级分支 → `##`，深层主题 → 标题/列表，保留备注 |
| Markdown | PowerPoint | 按 `#` / `---` / `##` 生成真实 16:9 .pptx（封面、议程、章节页、讲者备注） |
| PowerPoint | Markdown | 用 Apache POI 读取幻灯片标题、正文要点与讲者备注，还原 Markdown 大纲 |
| 思维导图 | draw.io / Excalidraw | 树结构 + 分支配色 + 标记转换为可编辑图形 |

API：

```bash
# 列出可转换目标
curl http://localhost:8080/v1/artifacts/art_xxx/conversions

# Markdown -> 思维导图
curl -X POST http://localhost:8080/v1/artifacts/art_md/conversions \
  -H 'Content-Type: application/json' \
  -d '{"targetFormat":"mindmap","title":"产品规划脑图"}'

# 思维导图 -> Markdown
curl -X POST http://localhost:8080/v1/artifacts/art_map/conversions \
  -H 'Content-Type: application/json' \
  -d '{"targetFormat":"markdown"}'

# Markdown -> PowerPoint
curl -X POST http://localhost:8080/v1/artifacts/art_md/conversions \
  -H 'Content-Type: application/json' \
  -d '{"targetFormat":"pptx","title":"产品规划汇报"}'

# PowerPoint -> Markdown
curl -X POST http://localhost:8080/v1/artifacts/art_pptx/conversions \
  -H 'Content-Type: application/json' \
  -d '{"targetFormat":"markdown"}'
```

转换产物会记录：

- `deliverableFormat`、`title`、`generator=conversion`；
- `convertedFromArtifactId`、`convertedFromFormat`；
- PPTX 额外记录 `slideCount`、`slides`（逐页标题/要点/备注）、`outline`。

## 5. 本地预览

控制台识别 `mindmap` 格式后，用纯 SVG 渲染：

- 中心主题居中，一级分支左右交替（XMind 平衡布局）；
- 分支按主题色板着色，深层节点使用白色卡片 + 主题色描边；
- 节点标题自动换行，markers 显示为 ①②③ / ★ / ⚑ / ?；
- 悬停显示 note 备注；
- 顶部显示主题数、深度与关联线数量。

## 6. 测试

- `MindMapCodecTest`：Markdown ↔ 树、XMind content.json、标记/标签/关联线、draw.io/Excalidraw 渲染；
- `DeliverableConversionEngineTest`：md ↔ mindmap、mindmap → draw.io/Excalidraw、目标矩阵；
- `PptxMarkdownReaderTest`：Markdown → PPTX → Markdown 往返；
- `DeliverableIntegrationTest#convertsMarkdownToMindMapAndBackThroughTheApi`；
- `DeliverableIntegrationTest#convertsMarkdownToPptxAndBackThroughTheApi`。
