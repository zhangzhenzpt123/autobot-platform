package com.example.grokbot.deliverable.architecture;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import javax.xml.parsers.DocumentBuilderFactory;
import org.junit.jupiter.api.Test;

class ArchitectureDocumentTest {

    private static final String JSON = """
            {
              "type": "architecture",
              "version": "1.0",
              "title": "AI 客服系统架构",
              "description": "面向中小企业的智能客服",
              "style": {"theme": "blueprint", "layout": "layered", "direction": "LR",
                        "showLegend": true},
              "groups": [
                {"id": "client", "title": "客户端", "kind": "zone", "tone": "blue"},
                {"id": "service", "title": "服务层", "kind": "zone", "tone": "teal"},
                {"id": "data", "title": "数据层", "kind": "zone", "tone": "amber"}
              ],
              "nodes": [
                {"id": "web", "title": "Web 控制台", "subtitle": "运营入口",
                 "group": "client", "kind": "client", "tech": "React"},
                {"id": "gateway", "title": "API 网关", "subtitle": "鉴权/限流",
                 "group": "client", "kind": "gateway", "tech": "Kong"},
                {"id": "chat", "title": "会话服务", "subtitle": "多轮对话",
                 "group": "service", "kind": "service", "tech": "Spring Boot"},
                {"id": "db", "title": "PostgreSQL", "subtitle": "会话数据",
                 "group": "data", "kind": "database", "tech": "主从"}
              ],
              "edges": [
                {"id": "e1", "from": "web", "to": "gateway", "label": "HTTPS",
                 "kind": "sync", "protocol": "HTTPS"},
                {"id": "e2", "from": "gateway", "to": "chat", "label": "REST",
                 "kind": "sync"},
                {"id": "e3", "from": "chat", "to": "db", "label": "SQL", "kind": "data"}
              ]
            }
            """;

    @Test
    void parsesLayoutsAndRendersSvgAndDrawio() throws Exception {
        ArchitectureDocument document = ArchitectureDocument.parse(JSON, "兜底标题");
        assertThat(document.title()).isEqualTo("AI 客服系统架构");
        assertThat(document.groups()).hasSize(3);
        assertThat(document.nodes()).hasSize(4);
        assertThat(document.edges()).hasSize(3);

        ArchitectureLayout.Layout layout = ArchitectureLayout.compute(document);
        assertThat(layout.width()).isGreaterThan(600);
        assertThat(layout.height()).isGreaterThan(300);
        assertThat(layout.groups()).hasSize(3);
        assertThat(layout.nodes()).hasSize(4);
        assertThat(layout.nodes().get(0).x()).isLessThan(layout.nodes().get(2).x());
        assertThat(layout.edges()).hasSize(3);

        String svg = ArchitectureSvgRenderer.render(document);
        assertThat(svg).startsWith("<svg").contains("AI 客服系统架构")
                .contains("Web 控制台").contains("PostgreSQL").contains("HTTPS")
                .contains("</svg>");
        var svgFactory = DocumentBuilderFactory.newInstance();
        svgFactory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
        var svgXml = svgFactory.newDocumentBuilder().parse(new ByteArrayInputStream(
                svg.getBytes(StandardCharsets.UTF_8)));
        assertThat(svgXml.getDocumentElement().getTagName()).isEqualTo("svg");

        String drawio = ArchitectureDrawioExporter.render(document);
        var factory = DocumentBuilderFactory.newInstance();
        factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
        var xml = factory.newDocumentBuilder().parse(new ByteArrayInputStream(
                drawio.getBytes(StandardCharsets.UTF_8)));
        assertThat(xml.getDocumentElement().getTagName()).isEqualTo("mxfile");
        assertThat(xml.getElementsByTagName("mxCell").getLength()).isGreaterThan(4);
        assertThat(drawio).contains("Web 控制台").contains("e2").contains("n-chat");
        boolean htmlLabel = false;
        var cells = xml.getElementsByTagName("mxCell");
        for (int i = 0; i < cells.getLength(); i++) {
            var cell = (org.w3c.dom.Element) cells.item(i);
            if ("n-web".equals(cell.getAttribute("id"))) {
                htmlLabel = cell.getAttribute("value").contains("<b>")
                        && cell.getAttribute("value").contains("Web 控制台");
            }
        }
        assertThat(htmlLabel).isTrue();
    }

    @Test
    void defaultReferenceArchitectureIsValidAndRoundTrips() {
        ArchitectureDocument document = ArchitectureDocument.defaultFor("平台架构",
                "多 Agent 平台", List.of("任务服务", "交付服务"));
        assertThat(document.groups().size()).isGreaterThanOrEqualTo(5);
        assertThat(document.groups()).extracting(ArchitectureDocument.Group::title)
                .contains("AI 能力");
        assertThat(document.nodes().size()).isGreaterThanOrEqualTo(18);
        assertThat(document.edges().size()).isGreaterThanOrEqualTo(8);
        assertThat(document.toJson()).contains("\"type\" : \"architecture\"");

        ArchitectureDocument reparsed = ArchitectureDocument.parse(document.toJson(), "平台架构");
        assertThat(reparsed.nodes()).hasSize(document.nodes().size());
        assertThat(reparsed.edges()).hasSize(document.edges().size());
    }

    @Test
    void honoursManualCoordinates() {
        String manual = JSON.replace("\"layout\": \"layered\"", "\"layout\": \"manual\"")
                .replace("\"kind\": \"client\", \"tech\": \"React\"",
                        "\"kind\": \"client\", \"tech\": \"React\", \"x\": 80, \"y\": 160")
                .replace("\"kind\": \"gateway\", \"tech\": \"Kong\"",
                        "\"kind\": \"gateway\", \"tech\": \"Kong\", \"x\": 340, \"y\": 160")
                .replace("\"kind\": \"service\", \"tech\": \"Spring Boot\"",
                        "\"kind\": \"service\", \"tech\": \"Spring Boot\", \"x\": 600, \"y\": 160")
                .replace("\"kind\": \"database\", \"tech\": \"主从\"",
                        "\"kind\": \"database\", \"tech\": \"主从\", \"x\": 860, \"y\": 160");
        ArchitectureDocument document = ArchitectureDocument.parse(manual, "手动布局");
        ArchitectureLayout.Layout layout = ArchitectureLayout.compute(document);
        ArchitectureLayout.NodeBox web = layout.node("web");
        ArchitectureLayout.NodeBox db = layout.node("db");
        assertThat(web.x()).isEqualTo(80);
        assertThat(db.x()).isEqualTo(860);
        assertThat(db.y()).isEqualTo(160);
    }
}
