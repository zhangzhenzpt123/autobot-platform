package com.example.grokbot.attachment;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.junit.jupiter.api.Test;

class AttachmentParserTest {

    private final AttachmentParser parser = new AttachmentParser();

    @Test
    void parsesTextMarkdownAndHtml() {
        var markdown = parser.parse("notes.md", "text/markdown",
                "# 标题\n\n正文内容".getBytes(StandardCharsets.UTF_8));
        assertThat(markdown.kind()).isEqualTo("text");
        assertThat(markdown.text()).contains("正文内容");
        assertThat(markdown.summary()).contains("标题");

        var html = parser.parse("page.html", "text/html",
                "<html><body>Hello</body></html>".getBytes(StandardCharsets.UTF_8));
        assertThat(html.kind()).isEqualTo("text");
        assertThat(html.metadata()).containsEntry("html", true);
    }

    @Test
    void parsesDocxAndXlsxZipDocuments() {
        Map<String, String> docxEntries = new LinkedHashMap<>();
        docxEntries.put("word/document.xml",
                "<w:document><w:body><w:p><w:r><w:t>Hello DOCX</w:t></w:r></w:p>"
                        + "<w:p><w:r><w:t>Second paragraph</w:t></w:r></w:p></w:body></w:document>");
        var docx = parser.parse("doc.docx",
                "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
                zip(docxEntries));
        assertThat(docx.kind()).isEqualTo("document");
        assertThat(docx.text()).contains("Hello DOCX").contains("Second paragraph");

        Map<String, String> xlsxEntries = new LinkedHashMap<>();
        xlsxEntries.put("xl/sharedStrings.xml",
                "<sst><si><t>Name</t></si><si><t>Value</t></si></sst>");
        xlsxEntries.put("xl/worksheets/sheet1.xml",
                "<worksheet><sheetData><row><c t=\"s\"><v>0</v></c><c t=\"s\"><v>1</v></c></row>"
                        + "<row><c t=\"inlineStr\"><is><t>AutoBot</t></is></c><c><v>42</v></c></row>"
                        + "</sheetData></worksheet>");
        var xlsx = parser.parse("data.xlsx",
                "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
                zip(xlsxEntries));
        assertThat(xlsx.kind()).isEqualTo("spreadsheet");
        assertThat(xlsx.text()).contains("Name").contains("Value")
                .contains("AutoBot").contains("42");
    }

    @Test
    void parsesDrawioXmlAsTextWithSuggestedFormat() {
        String mxfile = "<mxfile><diagram name=\"BPMN\"><mxGraphModel><root>"
                + "<mxCell id=\"0\"/><mxCell id=\"1\" parent=\"0\"/></root></mxGraphModel></diagram></mxfile>";
        var parsed = parser.parse("process.drawio", "application/vnd.jgraph.mxfile",
                mxfile.getBytes(StandardCharsets.UTF_8));
        assertThat(parsed.kind()).isEqualTo("text");
        assertThat(parsed.text()).contains("<mxfile");
        assertThat(parsed.metadata()).containsEntry("suggestedFormat", "drawio");
    }

    @Test
    void parsesPosDiagrams() {
        String sequence = """
                {"diagram":{"elements":{"elements":{
                  "title":{"name":"text","textBlock":[{"text":"登录时序图"}]},
                  "life1":{"name":"uml2_5_sequence_life_line","props":{"x":100},"textBlock":[{"text":"用户"}]},
                  "life2":{"name":"uml2_5_sequence_life_line","props":{"x":300},"textBlock":[{"text":"服务"}]},
                  "msg":{"name":"linker","text":"登录","from":{"x":110},"to":{"x":310},"points":[{"y":120}]}
                }}}}
                """;
        var seq = parser.parse("login.pos", "application/json",
                sequence.getBytes(StandardCharsets.UTF_8));
        assertThat(seq.kind()).isEqualTo("pos");
        assertThat(seq.metadata()).containsEntry("posType", "sequence")
                .containsEntry("suggestedFormat", "drawio");
        assertThat(seq.text()).contains("登录时序图").contains("登录");

        String mindmap = """
                {"diagram":{"elements":{"title":"旅行攻略","children":[
                  {"title":"准备","children":[{"title":"签证"}]}
                ]}}}
                """;
        var mind = parser.parse("travel.pos", "application/json",
                mindmap.getBytes(StandardCharsets.UTF_8));
        assertThat(mind.kind()).isEqualTo("pos");
        assertThat(mind.metadata()).containsEntry("posType", "mindmap")
                .containsEntry("suggestedFormat", "markdown");
        assertThat(mind.text()).contains("旅行攻略").contains("签证");
    }

    @Test
    void parsesImageDimensions() {
        byte[] png = Base64.getDecoder().decode(
                "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mP8/x8AAusB9Wl2n1cAAAAASUVORK5CYII=");
        var image = parser.parse("pixel.png", "image/png", png);
        assertThat(image.kind()).isEqualTo("image");
        assertThat(image.metadata()).containsEntry("width", 1).containsEntry("height", 1);
        assertThat(image.text()).isEmpty();
    }

    private static byte[] zip(Map<String, String> entries) {
        try {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            try (ZipOutputStream zip = new ZipOutputStream(out)) {
                for (var entry : entries.entrySet()) {
                    zip.putNextEntry(new ZipEntry(entry.getKey()));
                    zip.write(entry.getValue().getBytes(StandardCharsets.UTF_8));
                    zip.closeEntry();
                }
            }
            return out.toByteArray();
        } catch (Exception error) {
            throw new IllegalStateException(error);
        }
    }
}