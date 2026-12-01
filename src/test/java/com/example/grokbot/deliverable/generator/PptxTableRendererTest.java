package com.example.grokbot.deliverable.generator;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.ByteArrayInputStream;
import java.util.List;
import java.util.Map;
import org.apache.poi.xslf.usermodel.XMLSlideShow;
import org.apache.poi.xslf.usermodel.XSLFTable;
import org.junit.jupiter.api.Test;

class PptxTableRendererTest {

    private static final String DECK = """
            # 季度经营数据
            > 面向管理层 / 数据驱动
            ---
            ## 渠道表现
            | 渠道 | 收入(万) | 增长 |
            | --- | --- | --- |
            | 官网 | 120 | 12% |
            | 伙伴 | 80 | 8% |
            ---
            ## 结论 / 下一步
            - 加大伙伴渠道投入
            """;

    @Test
    void rendersMarkdownTableAsEditablePowerPointTable() throws Exception {
        PptxRenderer.Rendered rendered = PptxRenderer.render("季度经营数据", "面向管理层",
                DECK, List.of(), Map.of("pptTemplate", "executive", "pptTheme", "corporate"),
                null);

        assertThat(rendered.bytes()).startsWith((byte) 0x50, (byte) 0x4b);
        assertThat(rendered.slides()).anySatisfy(slide -> {
            if ("渠道表现".equals(slide.get("title"))) {
                assertThat(slide).containsKey("table");
            }
        });
        assertThat(rendered.outline())
                .contains("| 渠道 | 收入(万) | 增长 |")
                .contains("| 官网 | 120 | 12% |");

        try (XMLSlideShow ppt = new XMLSlideShow(
                new ByteArrayInputStream(rendered.bytes()))) {
            XSLFTable table = ppt.getSlides().stream()
                    .flatMap(slide -> slide.getShapes().stream())
                    .filter(XSLFTable.class::isInstance)
                    .map(XSLFTable.class::cast)
                    .findFirst()
                    .orElse(null);
            assertThat(table).isNotNull();
            assertThat(table.getRows()).hasSize(3);
            assertThat(table.getRows().get(0).getCells().get(0).getText()).isEqualTo("渠道");
            assertThat(table.getRows().get(1).getCells().get(0).getText()).isEqualTo("官网");
            assertThat(table.getRows().get(1).getCells().get(1).getText()).isEqualTo("120");
            assertThat(table.getRows().get(2).getCells().get(2).getText()).isEqualTo("8%");
        }
    }

    @Test
    void metadataRecordsTableShape() {
        PptxRenderer.Rendered rendered = PptxRenderer.render("数据页", "", """
                # 数据页
                ---
                ## 渠道
                | 渠道 | 收入 |
                | --- | --- |
                | 官网 | 120 |
                """, List.of(), Map.of(), null);

        assertThat(rendered.slides()).anySatisfy(slide -> {
            if ("渠道".equals(slide.get("title"))) {
                Object table = slide.get("table");
                assertThat(table).isInstanceOf(Map.class);
                @SuppressWarnings("unchecked")
                Map<String, Object> tableInfo = (Map<String, Object>) table;
                assertThat(tableInfo)
                        .containsEntry("columns", 2)
                        .containsEntry("rows", 1);
            }
        });
    }
}
