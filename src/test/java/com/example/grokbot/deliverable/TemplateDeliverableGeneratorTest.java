package com.example.grokbot.deliverable;

import static org.assertj.core.api.Assertions.assertThat;

import com.example.grokbot.deliverable.generator.TemplateDeliverableGenerator;
import com.fasterxml.jackson.databind.JsonNode;
import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import javax.xml.parsers.DocumentBuilderFactory;
import org.junit.jupiter.api.Test;
import reactor.test.StepVerifier;

class TemplateDeliverableGeneratorTest {

    private final TemplateDeliverableGenerator generator = new TemplateDeliverableGenerator();

    private DeliverableRequest request(DeliverableFormat format, String prompt, String content) {
        return new DeliverableRequest("u1", "bot-builtin", "task-1", format, "测试交付物",
                prompt, content, Map.of());
    }

    private DeliverableDocument generate(DeliverableRequest request) {
        return generator.generate(request).block();
    }

    @Test
    void rendersStandaloneHtmlDeliverable() {
        DeliverableDocument document = generate(request(DeliverableFormat.HTML,
                "生成产品发布说明", "# 发布说明\n\n## 亮点\n- 更快的任务执行\n- 新的审批中心\n\n## 升级步骤\n- 执行升级脚本\n"));
        assertThat(document.fileName()).endsWith(".html");
        assertThat(document.mimeType()).isEqualTo("text/html");
        assertThat(document.content()).startsWith("<!DOCTYPE html>").contains("<title>").contains("AutoBot");
        assertThat(document.content()).contains("发布说明").contains("更快的任务执行");
    }

    @Test
    void escapesHtmlInTitleAndContent() {
        DeliverableDocument document = generate(request(DeliverableFormat.HTML,
                "标题注入测试", "# <script>alert(1)</script>\n\n- <img src=x onerror=alert(2)>\n"));
        assertThat(document.content()).doesNotContain("<script>alert(1)</script>")
                .doesNotContain("<img src=x onerror=alert(2)>");
        assertThat(document.content()).contains("&lt;script&gt;");
    }

    @Test
    void rendersMarkdownDeliverable() {
        DeliverableDocument document = generate(request(DeliverableFormat.MARKDOWN,
                "竞品分析", "# 竞品分析\n\n## 市场\n- 玩家 A\n- 玩家 B\n"));
        assertThat(document.fileName()).endsWith(".md");
        assertThat(document.content()).startsWith("# ").contains("## 市场").contains("- 玩家 A");
    }

    @Test
    void rendersPptxWithDesignMetadataAndDropsRawAssetsFromArtifactMetadata() {
        String png = "data:image/png;base64,iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mNk+A8AAQUBAScY42YAAAAASUVORK5CYII=";
        DeliverableRequest request = new DeliverableRequest("u1", "bot-pptx", "task-2",
                DeliverableFormat.PPTX, "设计测试", "生成 PPT",
                "# 设计测试\n> 主题测试\n---\n## 背景\n- 要点\n---\n## 结论 / 下一步\n- 行动\n",
                Map.of("pptTemplate", "editorial", "pptTheme", "rose", "pptIcons", false,
                        "pptAssets", Map.of("cover", png)));
        DeliverableDocument document = generate(request);

        assertThat(document.fileName()).endsWith(".pptx");
        assertThat(document.bytes()).startsWith((byte) 0x50, (byte) 0x4b);
        assertThat(document.metadata()).containsEntry("pptTemplate", "editorial")
                .containsEntry("pptTheme", "rose")
                .containsEntry("pptIconCount", 0)
                .doesNotContainKey("pptAssets");
        assertThat(((Number) document.metadata().get("pptImageCount")).intValue())
                .isGreaterThanOrEqualTo(1);
    }

    @Test
    void rendersValidDrawioXml() throws Exception {
        DeliverableDocument document = generate(request(DeliverableFormat.DRAWIO,
                "画架构图", null));
        assertThat(document.fileName()).endsWith(".drawio");
        var factory = DocumentBuilderFactory.newInstance();
        factory.setNamespaceAware(false);
        var xml = factory.newDocumentBuilder()
                .parse(new ByteArrayInputStream(document.content().getBytes(StandardCharsets.UTF_8)));
        assertThat(xml.getDocumentElement().getTagName()).isEqualTo("mxfile");
        assertThat(xml.getElementsByTagName("diagram").getLength()).isEqualTo(1);
        assertThat(xml.getElementsByTagName("mxGraphModel").getLength()).isEqualTo(1);
        assertThat(document.content()).contains("id=\"0\"").contains("id=\"1\"");
        assertThat(xml.getElementsByTagName("mxCell").getLength()).isGreaterThan(3);
    }

    @Test
    void rendersValidExcalidrawJson() {
        DeliverableDocument document = generate(request(DeliverableFormat.EXCALIDRAW,
                "画协作流程", null));
        assertThat(document.fileName()).endsWith(".excalidraw");
        JsonNode json = com.example.grokbot.common.util.JsonUtils.read(document.content());
        assertThat(json.path("type").asText()).isEqualTo("excalidraw");
        assertThat(json.path("version").asInt()).isEqualTo(2);
        assertThat(json.path("elements").isArray()).isTrue();
        assertThat(json.path("elements").size()).isGreaterThan(3);
        for (JsonNode element : json.path("elements")) {
            assertThat(element.path("id").asText()).isNotBlank();
            assertThat(element.path("type").asText()).isNotBlank();
            assertThat(element.path("seed").asLong()).isNotZero();
        }
    }

    @Test
    void rendersMermaidDiagramAndPreservesValidSource() {
        DeliverableDocument fallback = generate(request(DeliverableFormat.MERMAID,
                "画一个登录流程图", null));
        assertThat(fallback.fileName()).endsWith(".mmd");
        assertThat(fallback.mimeType()).isEqualTo("text/vnd.mermaid");
        assertThat(fallback.content()).startsWith("flowchart TD");
        assertThat(fallback.metadata()).containsEntry("generator", "template");

        String source = "sequenceDiagram\n  participant U as 用户\n  participant S as 服务\n  U->>S: 登录\n  S-->>U: 成功";
        DeliverableDocument preserved = generate(request(DeliverableFormat.MERMAID, "登录时序",
                source));
        assertThat(preserved.content()).isEqualTo(source);
        assertThat(preserved.metadata()).containsEntry("generator", "model");

        String withFrontmatter = "---\ntitle: 登录认证时序图\n---\nsequenceDiagram\n  U->>S: 登录";
        DeliverableDocument frontmatter = generate(request(DeliverableFormat.MERMAID, "登录",
                withFrontmatter));
        assertThat(frontmatter.content()).isEqualTo(withFrontmatter);
        assertThat(frontmatter.metadata()).containsEntry("generator", "model");
    }

    @Test
    void rendersOpenDesignJsonAndPreservesValidDesign() {
        DeliverableDocument fallback = generate(request(DeliverableFormat.OPEN_DESIGN,
                "设计一个应用首页", null));
        assertThat(fallback.fileName()).endsWith(".open-design.json");
        JsonNode json = com.example.grokbot.common.util.JsonUtils.read(fallback.content());
        assertThat(json.path("type").asText()).isEqualTo("open-design");
        assertThat(json.path("elements").isArray()).isTrue();
        assertThat(json.path("elements").size()).isGreaterThan(3);
        assertThat(fallback.metadata()).containsEntry("generator", "template");

        String design = "{\"type\":\"open-design\",\"version\":\"1.0\",\"title\":\"Demo\","
                + "\"canvas\":{\"width\":800,\"height\":600},\"elements\":["
                + "{\"type\":\"text\",\"x\":10,\"y\":10,\"w\":200,\"h\":30,\"text\":\"Hi\"}]}";
        DeliverableDocument preserved = generate(request(DeliverableFormat.OPEN_DESIGN, "设计",
                design));
        assertThat(preserved.content()).isEqualTo(design);
        assertThat(preserved.metadata()).containsEntry("generator", "model");
    }

    @Test
    void rendersSvgAndPreservesValidSvgSource() {
        DeliverableDocument fallback = generate(request(DeliverableFormat.SVG,
                "画一个产品架构信息图", null));
        assertThat(fallback.fileName()).endsWith(".svg");
        assertThat(fallback.mimeType()).isEqualTo("image/svg+xml");
        assertThat(fallback.content()).startsWith("<svg").contains("</svg>").contains("<title>");
        assertThat(fallback.metadata()).containsEntry("generator", "template");

        String source = "<svg xmlns=\"http://www.w3.org/2000/svg\" width=\"200\" height=\"100\" viewBox=\"0 0 200 100\">"
                + "<title>矢量测试</title><rect width=\"200\" height=\"100\" fill=\"#fff\"/>"
                + "<circle cx=\"50\" cy=\"50\" r=\"24\" fill=\"#0f766e\"/></svg>";
        DeliverableDocument preserved = generate(request(DeliverableFormat.SVG, "矢量",
                source));
        assertThat(preserved.content()).isEqualTo(source);
        assertThat(preserved.metadata()).containsEntry("generator", "model");
        assertThat(preserved.content()).contains("<title>矢量测试</title>");
    }

    @Test
    void rendersPptxDeckWithSlidesAndBinaryContent() throws Exception {
        String source = """
                # 产品发布路演
                > 面向管理层 / 简洁专业
                ---
                ## 市场痛点
                - 客服响应慢
                - 知识分散
                > 先讲清楚为什么现在必须做。
                ---
                ## 产品方案
                - 统一知识库
                - 多轮对话
                ---
                ## 路线图
                - Q1 内测
                - Q2 商业化
                ---
                ## 结论 / 下一步
                - 批准试点
                - 明确负责人
                """;
        DeliverableDocument document = generate(request(DeliverableFormat.PPTX, "产品发布路演",
                source));
        assertThat(document.fileName()).endsWith(".pptx");
        assertThat(document.mimeType()).contains("presentationml");
        assertThat(document.binary()).isTrue();
        assertThat(document.bytes().length).isGreaterThan(1000);
        assertThat(document.bytes()[0]).isEqualTo((byte) 0x50);
        assertThat(document.bytes()[1]).isEqualTo((byte) 0x4b);
        assertThat(document.content()).contains("## 市场痛点").contains("讲清楚为什么");
        assertThat(document.metadata()).containsEntry("generator", "model");
        assertThat(((Number) document.metadata().get("slideCount")).intValue()).isGreaterThanOrEqualTo(5);
        int notes = 0;
        try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(document.bytes()))) {
            ZipEntry entry;
            while ((entry = zip.getNextEntry()) != null) {
                if (entry.getName().startsWith("ppt/notesSlides/notesSlide")
                        && entry.getName().endsWith(".xml")) {
                    notes++;
                }
            }
        }
        assertThat(notes).isGreaterThanOrEqualTo(1);
    }

    @Test
    void rendersPptxFallbackDeckWhenModelOutputIsEmpty() {
        DeliverableDocument document = generate(request(DeliverableFormat.PPTX,
                "生成一份季度复盘 PPT", null));
        assertThat(document.fileName()).endsWith(".pptx");
        assertThat(document.binary()).isTrue();
        assertThat(document.bytes().length).isGreaterThan(1000);
        assertThat(document.metadata()).containsEntry("generator", "template");
        assertThat(document.content()).contains("## ").contains("结论");
    }

    @Test
    void deterministicBoilerplateUsesThePromptForStructure() {
        String boilerplate = "# Result\n\nDeterministic AgentScope run. The goal was analysed without an external model; no tool calls were required.\n\n## Goal\nGoal:\n生成季度复盘报告\n\n## Answer\nCompleted deterministically.";
        DeliverableDocument document = generate(new DeliverableRequest("u1", "bot-html", "task-9",
                DeliverableFormat.HTML, null, "生成季度复盘报告", boilerplate, Map.of()));
        assertThat(document.content()).contains("生成季度复盘报告");
        assertThat(document.content()).contains("背景与目标").contains("风险与应对");
    }

    @Test
    void promptOnlyDeliverablesCarryRichContent() {
        String prompt = "为一家 AI 客服 SaaS 公司生成产品发布材料，覆盖市场痛点、产品方案、RAG 架构、"
                + "差异化、商业模式、路线图与风险";

        DeliverableDocument ppt = generate(request(DeliverableFormat.PPTX, prompt, null));
        assertThat(((Number) ppt.metadata().get("slideCount")).intValue())
                .isGreaterThanOrEqualTo(9);
        assertThat(ppt.content()).contains("执行摘要").contains("市场与用户")
                .contains("商业模式与增长").contains("风险与下一步");

        DeliverableDocument architecture = generate(request(DeliverableFormat.ARCHITECTURE,
                prompt, null));
        JsonNode archJson = com.example.grokbot.common.util.JsonUtils.read(
                architecture.content());
        assertThat(archJson.path("nodes").size()).isGreaterThanOrEqualTo(18);
        assertThat(archJson.path("edges").size()).isGreaterThanOrEqualTo(16);
        assertThat(archJson.path("groups").size()).isGreaterThanOrEqualTo(5);

        DeliverableDocument mindmap = generate(request(DeliverableFormat.MINDMAP, prompt, null));
        JsonNode mapJson = com.example.grokbot.common.util.JsonUtils.read(mindmap.content());
        assertThat(countTopics(mapJson.path("root"))).isGreaterThanOrEqualTo(25);

        DeliverableDocument excalidraw = generate(request(DeliverableFormat.EXCALIDRAW,
                prompt, null));
        assertThat(com.example.grokbot.common.util.JsonUtils.read(excalidraw.content())
                .path("elements").size()).isGreaterThanOrEqualTo(30);

        DeliverableDocument design = generate(request(DeliverableFormat.OPEN_DESIGN, prompt,
                null));
        assertThat(com.example.grokbot.common.util.JsonUtils.read(design.content())
                .path("elements").size()).isGreaterThanOrEqualTo(30);

        DeliverableDocument svg = generate(request(DeliverableFormat.SVG, prompt, null));
        assertThat(svg.content()).contains("<linearGradient").contains("<svg")
                .contains("背景与目标").contains("关键洞察").contains("</svg>");
    }

    private int countTopics(JsonNode node) {
        int total = 1;
        for (JsonNode child : node.path("children")) {
            total += countTopics(child);
        }
        return total;
    }

    @Test
    void preservesAlreadyValidDrawioXml() {
        String xml = "<mxfile host=\"app.diagrams.net\"><diagram id=\"d\" name=\"Page-1\">"
                + "<mxGraphModel><root><mxCell id=\"0\"/><mxCell id=\"1\" parent=\"0\"/></root>"
                + "</mxGraphModel></diagram></mxfile>";
        DeliverableDocument document = generate(request(DeliverableFormat.DRAWIO, "x", xml));
        assertThat(document.content()).isEqualTo(xml);
    }
}