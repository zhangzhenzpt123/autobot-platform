package com.example.grokbot.tool.executor.deliverable;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;
import org.junit.jupiter.api.Test;

class DeliverableFormatSupportTest {

    @Test
    void validatesAndInspectsAllFourFormats() {
        var html = DeliverableFormatSupport.inspect("html",
                "<!DOCTYPE html><html><head><title>Demo</title></head><body><h1>Hi</h1></body></html>");
        assertThat(html.valid()).isTrue();
        assertThat(html.title()).isEqualTo("Demo");

        var markdown = DeliverableFormatSupport.inspect("markdown",
                "# 标题\n\n## 章节\n\n- 要点");
        assertThat(markdown.valid()).isTrue();
        assertThat(markdown.title()).isEqualTo("标题");
        assertThat(markdown.details()).containsEntry("headings", 2);

        var drawio = DeliverableFormatSupport.inspect("drawio",
                "<mxfile><diagram name=\"Arch\"><mxGraphModel><root>"
                        + "<mxCell id=\"0\"/><mxCell id=\"1\" parent=\"0\"/>"
                        + "<mxCell id=\"2\" value=\"API\" vertex=\"1\" parent=\"1\">"
                        + "<mxGeometry x=\"10\" y=\"10\" width=\"120\" height=\"60\" as=\"geometry\"/>"
                        + "</mxCell></root></mxGraphModel></diagram></mxfile>");
        assertThat(drawio.valid()).isTrue();
        assertThat(drawio.details()).containsEntry("vertices", 1);
        assertThat(drawio.details()).containsEntry("cells", 3);

        var svg = DeliverableFormatSupport.inspect("svg",
                "<svg xmlns=\"http://www.w3.org/2000/svg\" viewBox=\"0 0 100 100\"><title>图标</title><rect width=\"100\" height=\"100\"/></svg>");
        assertThat(svg.valid()).isTrue();
        assertThat(svg.title()).isEqualTo("图标");
        assertThat(svg.details()).containsEntry("elements", 1);

        var excalidraw = DeliverableFormatSupport.inspect("excalidraw",
                "{\"type\":\"excalidraw\",\"elements\":[{\"id\":\"a\",\"type\":\"text\","
                        + "\"text\":\"Board\",\"x\":10,\"y\":20,\"width\":80,\"height\":24}]}");
        assertThat(excalidraw.valid()).isTrue();
        assertThat(excalidraw.details()).containsEntry("elements", 1);
        assertThat(excalidraw.title()).isEqualTo("Board");

        var mindmap = DeliverableFormatSupport.inspect("mindmap",
                "{\"type\":\"mindmap\",\"version\":\"1.0\",\"title\":\"规划\",\"root\":"
                        + "{\"id\":\"root\",\"title\":\"平台\",\"children\":"
                        + "[{\"id\":\"b1\",\"title\":\"运行时\"}]}}");
        assertThat(mindmap.valid()).isTrue();
        assertThat(mindmap.title()).isEqualTo("规划");
        assertThat(mindmap.details()).containsEntry("topics", 2);
        assertThat(mindmap.details()).containsEntry("depth", 2);

        var architecture = DeliverableFormatSupport.inspect("architecture",
                "{\"type\":\"architecture\",\"title\":\"平台架构\",\"nodes\":"
                        + "[{\"id\":\"api\",\"title\":\"API 网关\",\"kind\":\"gateway\"},"
                        + "{\"id\":\"db\",\"title\":\"数据库\",\"kind\":\"database\"}],"
                        + "\"edges\":[{\"id\":\"e1\",\"from\":\"api\",\"to\":\"db\"}]}");
        assertThat(architecture.valid()).isTrue();
        assertThat(architecture.title()).isEqualTo("平台架构");
        assertThat(architecture.details()).containsEntry("nodes", 2);
        assertThat(architecture.details()).containsEntry("edges", 1);
    }

    @Test
    void fileExtensionWinsOverMindmapKeywordInTheFileName() {
        var drawio = artifact("tokyo-3day-mindmap.drawio", "application/xml");
        var markdown = artifact("tokyo-3day-mindmap.md", "text/markdown");
        var mindmap = artifact("tokyo-3day-mindmap.mindmap.json",
                "application/vnd.autobot.mindmap+json");

        assertThat(DeliverableFormatSupport.detectFormat(drawio)).isEqualTo("drawio");
        assertThat(DeliverableFormatSupport.detectFormat(markdown)).isEqualTo("markdown");
        assertThat(DeliverableFormatSupport.detectFormat(mindmap)).isEqualTo("mindmap");
    }

    private com.example.grokbot.artifact.domain.Artifact artifact(String name, String mime) {
        return new com.example.grokbot.artifact.domain.Artifact("art_test", "user", null, null,
                null, name, mime, com.example.grokbot.common.enums.ArtifactType.DOCUMENT,
                10L, "key", 1, null, Map.of(), java.time.Instant.now(),
                java.time.Instant.now());
    }

    @Test
    void recognizesDiagramMimeTypesAsEditableText() {
        assertThat(DeliverableFormatSupport.isTextMime("application/vnd.jgraph.mxfile")).isTrue();
        assertThat(DeliverableFormatSupport.isTextMime("application/vnd.excalidraw+json")).isTrue();
        assertThat(DeliverableFormatSupport.isTextMime("application/vnd.autobot.mindmap+json")).isTrue();
        assertThat(DeliverableFormatSupport.isTextMime("text/html")).isTrue();
        assertThat(DeliverableFormatSupport.isTextMime("image/png")).isFalse();
    }

    @Test
    void validatesMermaidSyntaxWithRealLineChecks() {
        var valid = DeliverableFormatSupport.inspect("mermaid",
                "flowchart TD\n  A[\"开始\"] --> B[\"结束\"]\n");
        assertThat(valid.valid()).isTrue();
        assertThat(valid.details()).containsEntry("diagramType", "flowchart");
        assertThat(valid.details()).containsEntry("syntaxErrors", 0);

        var broken = DeliverableFormatSupport.inspect("mermaid",
                "flowchart TD\n  subgraph One\n    A --> B\n");
        assertThat(broken.valid()).isFalse();
        assertThat(broken.message()).contains("never closed");
        assertThat(broken.details()).containsEntry("syntaxErrors", 1);
    }

    @Test
    void rejectsInvalidMarkupAndJson() {
        assertThat(DeliverableFormatSupport.inspect("html", "plain text").valid()).isFalse();
        assertThat(DeliverableFormatSupport.inspect("drawio", "<broken>").valid()).isFalse();
        assertThat(DeliverableFormatSupport.inspect("excalidraw", "{}").valid()).isFalse();
        assertThat(DeliverableFormatSupport.inspect("mindmap", "{}").valid()).isFalse();
        assertThat(DeliverableFormatSupport.inspect("architecture", "{}").valid()).isFalse();
        assertThat(DeliverableFormatSupport.inspect("markdown", "  ").valid()).isFalse();
    }
}