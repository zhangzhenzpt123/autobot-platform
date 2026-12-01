package com.example.grokbot.deliverable.mindmap;

import static org.assertj.core.api.Assertions.assertThat;

import com.example.grokbot.common.util.JsonUtils;
import org.junit.jupiter.api.Test;

class MindMapCodecTest {

    @Test
    void importsMarkdownOutlineIntoAnXMindStyleTree() {
        String markdown = """
                # 旅行计划
                > 东京五日游，两人同行
                ## 行前准备
                - 护照
                - 签证
                  - 照片
                ## 行程
                - 浅草寺
                - 秋叶原
                """;
        MindMapCodec.Document document = MindMapCodec.fromMarkdown(markdown, "备用标题");

        assertThat(document.title()).isEqualTo("旅行计划");
        assertThat(document.topicCount()).isEqualTo(8);
        assertThat(document.root().note()).contains("东京五日游");
        assertThat(document.root().children()).extracting(MindMapCodec.Topic::title)
                .containsExactly("行前准备", "行程");
        MindMapCodec.Topic visa = document.root().children().get(0).children().get(1);
        assertThat(visa.title()).isEqualTo("签证");
        assertThat(visa.children()).extracting(MindMapCodec.Topic::title)
                .containsExactly("照片");

        String json = MindMapCodec.toJson(document);
        var node = JsonUtils.read(json);
        assertThat(node.path("type").asText()).isEqualTo("mindmap");
        assertThat(node.path("root").path("title").asText()).isEqualTo("旅行计划");
        assertThat(node.path("meta").path("topics").asInt()).isEqualTo(8);

        MindMapCodec.Document reparsed = MindMapCodec.parse(json, "备用标题");
        assertThat(reparsed.topicCount()).isEqualTo(8);
        assertThat(reparsed.depth()).isEqualTo(4);
    }

    @Test
    void exportsBackToMarkdownWithTheSameHierarchy() {
        String markdown = """
                # 产品规划
                ## 用户
                - 运营
                - 客服
                   - 一线坐席
                ## 方案
                - 统一知识库
                """;
        MindMapCodec.Document document = MindMapCodec.fromMarkdown(markdown, "产品规划");
        String exported = MindMapCodec.toMarkdown(document);

        assertThat(exported).contains("# 产品规划")
                .contains("## 用户")
                .contains("一线坐席")
                .contains("## 方案")
                .contains("统一知识库");

        MindMapCodec.Document reparsed = MindMapCodec.fromMarkdown(exported, "产品规划");
        assertThat(reparsed.title()).isEqualTo("产品规划");
        assertThat(reparsed.topicCount()).isEqualTo(document.topicCount());
        assertThat(titles(reparsed.root())).isEqualTo(titles(document.root()));
    }

    @Test
    void acceptsNativeXMindContentJson() {
        String xmind = """
                [{
                  "id": "sheet-1",
                  "class": "sheet",
                  "title": "客服产品规划",
                  "rootTopic": {
                    "id": "root-topic",
                    "title": "AI 客服",
                    "notes": {"plain": {"content": "面向中小企业的智能客服"}},
                    "children": {
                      "attached": [
                        {
                          "id": "branch-1",
                          "title": "市场",
                          "markers": [{"markerId": "star"}],
                          "labels": ["重点"],
                          "children": {
                            "attached": [
                              {"id": "leaf-1", "title": "响应时效"}
                            ]
                          }
                        }
                      ]
                    }
                  }
                }]
                """;
        MindMapCodec.Document document = MindMapCodec.parse(xmind, "兜底标题");

        assertThat(document.title()).isEqualTo("客服产品规划");
        assertThat(document.root().title()).isEqualTo("AI 客服");
        assertThat(document.root().note()).contains("中小企业");
        assertThat(document.root().children().get(0).markers()).containsExactly("star");
        assertThat(document.root().children().get(0).labels()).containsExactly("重点");
        assertThat(document.root().children().get(0).children().get(0).title())
                .isEqualTo("响应时效");
    }

    @Test
    void keepsMarkersLabelsNotesAndRelationships() {
        String json = """
                {
                  "type": "mindmap",
                  "version": "1.0",
                  "title": "发布计划",
                  "layout": "balanced",
                  "theme": {"id": "autobot", "background": "#f8fafc", "line": "#94a3b8",
                            "palette": ["#2563eb", "#0f766e"]},
                  "root": {
                    "id": "root",
                    "title": "v1.0 发布",
                    "note": "两周内上线",
                    "children": [
                      {"id": "b1", "title": "功能", "markers": ["priority-1"],
                       "labels": ["P0"], "note": "核心能力",
                       "children": [{"id": "b1-1", "title": "导出"}]},
                      {"id": "b2", "title": "风险", "markers": ["flag"]}
                    ]
                  },
                  "relationships": [{"from": "b1", "to": "b2", "label": "依赖"}]
                }
                """;
        MindMapCodec.Document document = MindMapCodec.parse(json, "发布计划");

        assertThat(document.topicCount()).isEqualTo(4);
        assertThat(document.depth()).isEqualTo(3);
        assertThat(document.relationships()).hasSize(1);
        assertThat(document.root().children().get(0).markers()).containsExactly("priority-1");
        assertThat(document.root().children().get(0).labels()).containsExactly("P0");

        String serialized = MindMapCodec.toJson(document);
        assertThat(serialized).contains("priority-1").contains("P0").contains("依赖");
    }

    @Test
    void rendersDrawioAndExcalidrawFromTheSameTree() {
        MindMapCodec.Document document = MindMapCodec.fromMarkdown(
                "# 平台架构\n\n## 接入层\n- 网关\n\n## 运行时\n- 任务队列\n", "平台架构");
        String drawio = MindMapCodec.toDrawio(document);
        assertThat(drawio).contains("<mxfile").contains("平台架构").contains("任务队列");
        String excalidraw = MindMapCodec.toExcalidraw(document);
        var json = JsonUtils.read(excalidraw);
        assertThat(json.path("type").asText()).isEqualTo("excalidraw");
        assertThat(json.path("elements").size()).isGreaterThan(5);
    }

    private java.util.List<String> titles(MindMapCodec.Topic root) {
        java.util.List<String> result = new java.util.ArrayList<>();
        walk(root, result);
        return result;
    }

    private void walk(MindMapCodec.Topic topic, java.util.List<String> result) {
        result.add(topic.title());
        for (MindMapCodec.Topic child : topic.children()) {
            walk(child, result);
        }
    }
}
