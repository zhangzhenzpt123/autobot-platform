package com.example.grokbot.deliverable.generator;

import static org.assertj.core.api.Assertions.assertThat;

import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.Test;

class PptxRendererTest {

    private static final String DECK = """
            # 产品发布计划
            > 面向管理层 / 简洁专业
            ---
            ## 市场痛点
            - 客户响应慢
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

    @Test
    void rendersTemplateThemeIconsAndCoverIllustration() {
        PptxRenderer.Rendered rendered = PptxRenderer.render("产品发布计划", "面向管理层",
                DECK, List.of(), Map.of("pptTemplate", "tech",
                        "pptTheme", "ocean"), "#7c3aed");

        assertThat(rendered.bytes()).startsWith((byte) 0x50, (byte) 0x4b);
        assertThat(rendered.template()).isEqualTo("tech");
        assertThat(rendered.theme()).isEqualTo("ocean");
        assertThat(rendered.iconCount()).isGreaterThan(0);
        assertThat(rendered.imageCount()).isGreaterThanOrEqualTo(1);
        assertThat(rendered.slideCount()).isGreaterThanOrEqualTo(5);
        assertThat(rendered.slides()).anySatisfy(slide ->
                assertThat(String.valueOf(slide.get("icon"))).isNotBlank());
        assertThat(mediaEntries(rendered.bytes())).isGreaterThanOrEqualTo(2);
        assertThat(rendered.outline()).contains("## 市场痛点").contains("统一知识库");
    }

    @Test
    void frontMatterSelectsDesignAndMetadataOverridesIt() {
        String source = """
                ---
                template: editorial
                theme: forest
                icons: false
                illustrations: false
                ---
                # 编辑风格
                > 杂志排版
                ---
                ## 背景
                - 一页一个观点
                ---
                ## 结论 / 下一步
                - 形成决策
                """;
        PptxRenderer.Rendered fromFrontMatter = PptxRenderer.render("编辑风格", "杂志排版",
                source, List.of(), Map.of(), null);
        assertThat(fromFrontMatter.template()).isEqualTo("editorial");
        assertThat(fromFrontMatter.theme()).isEqualTo("forest");
        assertThat(fromFrontMatter.iconCount()).isZero();
        assertThat(fromFrontMatter.imageCount()).isZero();

        PptxRenderer.Rendered overridden = PptxRenderer.render("编辑风格", "杂志排版", source,
                List.of(), Map.of("pptTemplate", "creative", "pptTheme", "sunset",
                        "pptIcons", true, "pptIllustrations", true), null);
        assertThat(overridden.template()).isEqualTo("creative");
        assertThat(overridden.theme()).isEqualTo("sunset");
        assertThat(overridden.iconCount()).isGreaterThan(0);
        assertThat(overridden.imageCount()).isGreaterThanOrEqualTo(1);
    }

    @Test
    void acceptsExternalPngAssetsFromMetadata() throws Exception {
        String png = "data:image/png;base64," + Base64.getEncoder()
                .encodeToString(solidPng(new Color(20, 120, 200)));
        PptxRenderer.Rendered rendered = PptxRenderer.render("资产测试", "MCP 图片",
                DECK, List.of(), Map.of("pptAssets", Map.of("cover", png),
                        "pptIcons", false), "#0f766e");

        assertThat(rendered.imageCount()).isGreaterThanOrEqualTo(1);
        assertThat(rendered.iconCount()).isZero();
        assertThat(mediaEntries(rendered.bytes())).isGreaterThanOrEqualTo(2);
    }

    @Test
    void rendersEveryTemplateAndTheme() {
        for (String template : List.of("aurora", "executive", "tech", "editorial", "creative")) {
            for (String theme : List.of("violet", "ocean", "forest", "sunset", "corporate",
                    "rose", "mono")) {
                PptxRenderer.Rendered rendered = PptxRenderer.render("模板矩阵", "测试",
                        DECK, List.of(), Map.of("pptTemplate", template, "pptTheme", theme),
                        null);
                assertThat(rendered.bytes()).startsWith((byte) 0x50, (byte) 0x4b);
                assertThat(rendered.template()).isEqualTo(template);
                assertThat(rendered.theme()).isEqualTo(theme);
            }
        }
    }

    private int mediaEntries(byte[] bytes) {
        int count = 0;
        try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(bytes))) {
            ZipEntry entry;
            while ((entry = zip.getNextEntry()) != null) {
                if (entry.getName().startsWith("ppt/media/")) {
                    count++;
                }
            }
        } catch (Exception error) {
            throw new AssertionError(error);
        }
        return count;
    }

    private byte[] solidPng(Color color) throws Exception {
        BufferedImage image = new BufferedImage(32, 18, BufferedImage.TYPE_INT_RGB);
        Graphics2D graphics = image.createGraphics();
        graphics.setColor(color);
        graphics.fillRect(0, 0, image.getWidth(), image.getHeight());
        graphics.dispose();
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ImageIO.write(image, "png", out);
        return out.toByteArray();
    }
}
