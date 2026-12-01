package com.example.grokbot.deliverable.quality;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class DeliverableQualityCheckerTest {

    @Test
    void flagsThinMarkdownAndRewardsStructuredContent() {
        var thin = DeliverableQualityChecker.inspect("markdown", "just a sentence", Map.of());
        assertThat(thin.findings()).extracting(DeliverableQualityChecker.Finding::code)
                .contains("markdown-missing-title", "markdown-thin", "markdown-no-bullets");
        assertThat(thin.score()).isLessThan(100);

        var rich = DeliverableQualityChecker.inspect("markdown", """
                # 产品发布说明

                本次发布聚焦多 Agent 协作与交付物质量，覆盖运行时、记忆与安全三条主线。

                ## 亮点

                - 双 Agent 框架真实适配，可按任务切换
                - 交付物校验失败自动修复
                - 记忆召回加入 MMR 多样性重排

                ## 升级步骤

                1. 备份 MongoDB
                2. 滚动重启应用
                3. 验证健康检查

                ## 风险提示

                本地沙箱不是安全边界，公网部署前必须完成认证、租户隔离、限流与持久化加固，
                并替换为集群化沙箱实现；默认内存配置仅用于本地开发与演示。
                """, Map.of());
        assertThat(rich.hasErrors()).isFalse();
        assertThat(rich.score()).isEqualTo(100);
    }

    @Test
    void flagsUnsafeOrThinHtml() {
        var html = DeliverableQualityChecker.inspect("html", """
                <html><head><title>Demo</title></head><body>
                <h1>Demo</h1><img src="a.png"><script>alert(1)</script>
                </body></html>
                """, Map.of());
        assertThat(html.findings()).extracting(DeliverableQualityChecker.Finding::code)
                .contains("html-inline-script", "html-img-missing-alt", "html-thin");
    }

    @Test
    void measuresMindMapDensityAndDepth() {
        String small = """
                {"type":"mindmap","title":"规划","root":{"id":"root","title":"平台",
                 "children":[{"id":"b1","title":"运行时"}]}}
                """;
        var report = DeliverableQualityChecker.inspect("mindmap", small, Map.of());
        assertThat(report.findings()).extracting(DeliverableQualityChecker.Finding::code)
                .contains("mindmap-too-small", "mindmap-too-shallow", "mindmap-few-branches");

        String rich = """
                {"type":"mindmap","title":"规划","root":{"id":"root","title":"平台","children":[
                  {"id":"b1","title":"运行时","children":[
                    {"id":"b1-1","title":"任务编排","children":[{"id":"b1-1-1","title":"CAS 抢占"}]},
                    {"id":"b1-2","title":"双框架"},
                    {"id":"b1-3","title":"事件流"}]},
                  {"id":"b2","title":"记忆","children":[
                    {"id":"b2-1","title":"L1 工作记忆"},
                    {"id":"b2-2","title":"向量召回"},
                    {"id":"b2-3","title":"MMR 重排"}]},
                  {"id":"b3","title":"交付物","children":[
                    {"id":"b3-1","title":"校验"},
                    {"id":"b3-2","title":"修复"},
                    {"id":"b3-3","title":"版本"}]}]}}
                """;
        var richReport = DeliverableQualityChecker.inspect("mindmap", rich, Map.of());
        assertThat(richReport.findings()).extracting(DeliverableQualityChecker.Finding::code)
                .doesNotContain("mindmap-too-small", "mindmap-too-shallow", "mindmap-few-branches");
    }

    @Test
    void findsDanglingEdgesAndUnknownGroupsInArchitecture() {
        String json = """
                {"type":"architecture","title":"架构","groups":[
                  {"id":"client","title":"客户端"}],
                 "nodes":[
                  {"id":"web","title":"控制台","group":"client"},
                  {"id":"api","title":"API","group":"missing-group"},
                  {"id":"db","title":"数据库"}],
                 "edges":[
                  {"id":"e1","from":"web","to":"api"},
                  {"id":"e2","from":"api","to":"cache"}]}
                """;
        var report = DeliverableQualityChecker.inspect("architecture", json, Map.of());
        assertThat(report.hasErrors()).isTrue();
        assertThat(report.findings()).extracting(DeliverableQualityChecker.Finding::code)
                .contains("architecture-unknown-group", "architecture-dangling-edge");
        assertThat(report.score()).isLessThan(60);
    }

    @Test
    void findsBrokenDrawioConnections() {
        String xml = """
                <mxfile><diagram name="Flow"><mxGraphModel><root>
                  <mxCell id="0"/><mxCell id="1" parent="0"/>
                  <mxCell id="a" value="开始" vertex="1" parent="1">
                    <mxGeometry x="10" y="10" width="120" height="60" as="geometry"/>
                  </mxCell>
                  <mxCell id="e1" edge="1" parent="1" source="a" target="ghost"/>
                </root></mxGraphModel></diagram></mxfile>
                """;
        var report = DeliverableQualityChecker.inspect("drawio", xml, Map.of());
        assertThat(report.hasErrors()).isTrue();
        assertThat(report.findings()).extracting(DeliverableQualityChecker.Finding::code)
                .contains("drawio-dangling-edge", "drawio-thin");

        var empty = DeliverableQualityChecker.inspect("drawio",
                "<mxfile><diagram><mxGraphModel><root><mxCell id=\"0\"/></root>"
                        + "</mxGraphModel></diagram></mxfile>", Map.of());
        assertThat(empty.findings()).extracting(DeliverableQualityChecker.Finding::code)
                .contains("drawio-no-vertices");
    }

    @Test
    void surfacesMermaidSyntaxIssuesThroughQualityReport() {
        var report = DeliverableQualityChecker.inspect("mermaid", """
                flowchart TD
                  subgraph One
                    A --> B
                """, Map.of());
        assertThat(report.hasErrors()).isTrue();
        assertThat(report.findings()).extracting(DeliverableQualityChecker.Finding::code)
                .contains("mermaid-unclosed-subgraph");
    }

    @Test
    void checksSvgLabelsAndViewBox() {
        var report = DeliverableQualityChecker.inspect("svg",
                "<svg xmlns=\"http://www.w3.org/2000/svg\"><rect width=\"10\" height=\"10\"/></svg>",
                Map.of());
        assertThat(report.findings()).extracting(DeliverableQualityChecker.Finding::code)
                .contains("svg-missing-viewbox", "svg-few-labels");
    }

    @Test
    void checksDeckDensityAndSpeakerNotes() {
        Map<String, Object> metadata = Map.of("slides", List.of(
                Map.of("title", "封面", "bullets", List.of()),
                Map.of("title", "章节", "bullets", List.of("a", "b", "c", "d", "e", "f", "g", "h")),
                Map.of("title", "结尾", "bullets", List.of("谢谢"), "notes", "收尾")));
        var report = DeliverableQualityChecker.inspect("pptx", "# 封面\n## 章节", metadata);
        assertThat(report.findings()).extracting(DeliverableQualityChecker.Finding::code)
                .contains("pptx-crowded-slides");
        assertThat(report.warnings()).isGreaterThanOrEqualTo(1);
    }

    @Test
    void emptyContentIsAnError() {
        var report = DeliverableQualityChecker.inspect("markdown", "   ", Map.of());
        assertThat(report.hasErrors()).isTrue();
        assertThat(report.score()).isZero();
    }
}
