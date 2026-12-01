package com.example.grokbot.deliverable.generator;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.Test;

class PptxMarkdownReaderTest {

    @Test
    void readsRenderedDeckBackIntoMarkdown() {
        String markdown = """
                # AI 客服产品路演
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
                ## 结论 / 下一步
                - 批准试点
                - 明确负责人
                """;
        List<PptxRenderer.SectionInput> sections = List.of(
                new PptxRenderer.SectionInput("市场痛点",
                        List.of("客服响应慢", "知识分散"), "先讲清楚为什么现在必须做。"),
                new PptxRenderer.SectionInput("产品方案",
                        List.of("统一知识库", "多轮对话"), ""),
                new PptxRenderer.SectionInput("结论 / 下一步",
                        List.of("批准试点", "明确负责人"), ""));
        PptxRenderer.Rendered rendered = PptxRenderer.render("AI 客服产品路演",
                "面向管理层 / 简洁专业", markdown, sections, "#7c3aed");

        assertThat(rendered.bytes().length).isGreaterThan(1000);
        assertThat(rendered.slideCount()).isGreaterThanOrEqualTo(4);

        String back = PptxMarkdownReader.toMarkdown(rendered.bytes());
        assertThat(back).contains("# AI 客服产品路演")
                .contains("## 市场痛点")
                .contains("客服响应慢")
                .contains("知识分散")
                .contains("## 产品方案")
                .contains("统一知识库")
                .contains("## 结论 / 下一步")
                .contains("批准试点");
    }

    @Test
    void rejectsEmptyContent() {
        org.assertj.core.api.Assertions.assertThatThrownBy(
                        () -> PptxMarkdownReader.toMarkdown(new byte[0]))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
