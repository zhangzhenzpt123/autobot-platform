package com.example.grokbot.deliverable.conversion;

import static org.assertj.core.api.Assertions.assertThat;

import com.example.grokbot.common.util.JsonUtils;
import org.junit.jupiter.api.Test;

class DeliverableConversionEngineTest {

    private final DeliverableConversionEngine engine = new DeliverableConversionEngine();

    @Test
    void markdownConvertsToMindMapDrawioAndExcalidraw() {
        String markdown = "# 旅行计划\n\n## 行前准备\n- 护照\n- 签证\n\n## 行程\n- 浅草寺\n- 秋叶原\n";
        var drawio = engine.convert("markdown", "drawio", markdown, "旅行脑图");
        assertThat(drawio.content()).contains("<mxfile").contains("行前准备").contains("浅草寺");
        var excalidraw = engine.convert("markdown", "excalidraw", markdown, "旅行脑图");
        var json = JsonUtils.read(excalidraw.content());
        assertThat(json.path("type").asText()).isEqualTo("excalidraw");
        assertThat(json.path("elements").size()).isGreaterThan(4);
    }

    @Test
    void mermaidFlowchartAndSequenceConvertToBothFormats() {
        String flowchart = "flowchart TD\n  A[开始] --> B{审批}\n  B -->|通过| C[结束]\n  B -->|驳回| D[退回]\n";
        var drawio = engine.convert("mermaid", "drawio", flowchart, "审批流程");
        assertThat(drawio.content()).contains("<mxfile").contains("审批").contains("退回");
        var excalidraw = engine.convert("mermaid", "excalidraw", flowchart, "审批流程");
        assertThat(JsonUtils.read(excalidraw.content()).path("elements").size()).isGreaterThan(4);

        String sequence = "sequenceDiagram\n  participant U as 用户\n  participant S as 服务\n  U->>S: 登录\n  S-->>U: 成功\n";
        var seqDrawio = engine.convert("mermaid", "drawio", sequence, "登录时序");
        assertThat(seqDrawio.content()).contains("<mxfile").contains("用户").contains("登录");
        var seqExcalidraw = engine.convert("mermaid", "excalidraw", sequence, "登录时序");
        assertThat(JsonUtils.read(seqExcalidraw.content()).path("elements").size()).isGreaterThan(4);
    }

    @Test
    void markdownConvertsToMindMapAndBackLosslessly() {
        String markdown = "# 旅行计划\n\n## 行前准备\n- 护照\n- 签证\n  - 照片\n\n## 行程\n- 浅草寺\n";
        var mindmap = engine.convert("markdown", "mindmap", markdown, "旅行脑图");
        var json = JsonUtils.read(mindmap.content());
        assertThat(json.path("type").asText()).isEqualTo("mindmap");
        assertThat(json.path("root").path("title").asText()).isEqualTo("旅行计划");
        assertThat(json.path("meta").path("topics").asInt()).isEqualTo(7);

        var back = engine.convert("mindmap", "markdown", mindmap.content(), "旅行脑图");
        assertThat(back.content()).contains("# 旅行计划")
                .contains("行前准备")
                .contains("照片")
                .contains("浅草寺");
        var reparsed = JsonUtils.read(engine.convert("markdown", "mindmap",
                back.content(), "旅行脑图").content());
        assertThat(reparsed.path("meta").path("topics").asInt()).isEqualTo(7);
    }

    @Test
    void mindMapConvertsToDrawioAndExcalidraw() {
        String markdown = "# 平台架构\n\n## 接入层\n- 网关\n\n## 运行时\n- 任务队列\n";
        var mindmap = engine.convert("markdown", "mindmap", markdown, "平台架构");
        var drawio = engine.convert("mindmap", "drawio", mindmap.content(), "平台架构");
        assertThat(drawio.content()).contains("<mxfile").contains("平台架构").contains("任务队列");
        var excalidraw = engine.convert("mindmap", "excalidraw", mindmap.content(), "平台架构");
        assertThat(JsonUtils.read(excalidraw.content()).path("elements").size())
                .isGreaterThan(5);
    }

    @Test
    void advertisesMindMapPptxAndTheirConversionTargets() {
        assertThat(engine.targets("markdown"))
                .containsExactly("mindmap", "pptx", "drawio", "excalidraw");
        assertThat(engine.targets("mindmap")).containsExactly("markdown", "drawio", "excalidraw");
        assertThat(engine.targets("pptx")).containsExactly("markdown");
        assertThat(engine.supports("markdown", "pptx")).isTrue();
        assertThat(engine.supports("pptx", "markdown")).isTrue();
        assertThat(engine.supports("mindmap", "markdown")).isTrue();
        assertThat(engine.supports("pptx", "mindmap")).isFalse();
    }

    @Test
    void architectureConvertsToEditableDrawioAndSvg() {
        String architecture = """
                {"type":"architecture","version":"1.0","title":"订单系统",
                 "style":{"theme":"teal","layout":"layered","direction":"LR"},
                 "groups":[{"id":"g1","title":"接入层"},{"id":"g2","title":"服务层"}],
                 "nodes":[
                   {"id":"api","title":"API 网关","group":"g1","kind":"gateway"},
                   {"id":"order","title":"订单服务","group":"g2","kind":"service"}
                 ],
                 "edges":[{"id":"e1","from":"api","to":"order","label":"REST","kind":"sync"}]}
                """;
        var drawio = engine.convert("architecture", "drawio", architecture, "订单系统");
        assertThat(drawio.content()).contains("<mxfile").contains("订单服务").contains("n-order");
        var svg = engine.convert("architecture", "svg", architecture, "订单系统");
        assertThat(svg.content()).startsWith("<svg").contains("订单系统").contains("</svg>");
        assertThat(engine.targets("architecture")).containsExactly("drawio", "svg");
        assertThat(engine.supports("architecture", "drawio")).isTrue();
    }

    @Test
    void htmlConvertsToOpenDesign() {
        String html = "<html><head><title>产品首页</title></head><body><h1>AutoBot</h1>"
                + "<h2>核心能力</h2><ul><li>多 Agent 协作</li><li>交付物管理</li></ul>"
                + "<h2>立即开始</h2><button>免费试用</button></body></html>";
        var design = engine.convert("html", "open-design", html, "HTML 设计稿");
        var json = JsonUtils.read(design.content());
        assertThat(json.path("type").asText()).isEqualTo("open-design");
        assertThat(json.path("title").asText()).isEqualTo("产品首页");
        assertThat(json.path("elements").size()).isGreaterThan(4);
    }
}
