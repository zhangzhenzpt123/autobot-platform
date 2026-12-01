package com.example.grokbot.deliverable.generator;

import com.example.grokbot.common.util.Texts;
import com.example.grokbot.deliverable.generator.pptx.PptTemplate;
import com.example.grokbot.deliverable.generator.pptx.PptTheme;
import com.example.grokbot.deliverable.generator.pptx.PptxDesign;
import com.example.grokbot.deliverable.generator.pptx.PptxIconLibrary;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.geom.Rectangle2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import javax.imageio.ImageIO;
import org.apache.poi.sl.usermodel.PictureData;
import org.apache.poi.sl.usermodel.PictureData.PictureType;
import org.apache.poi.sl.usermodel.Placeholder;
import org.apache.poi.sl.usermodel.ShapeType;
import org.apache.poi.sl.usermodel.TextParagraph.TextAlign;
import org.apache.poi.sl.usermodel.VerticalAlignment;
import org.apache.poi.xslf.usermodel.XMLSlideShow;
import org.apache.poi.xslf.usermodel.XSLFAutoShape;
import org.apache.poi.xslf.usermodel.XSLFNotes;
import org.apache.poi.xslf.usermodel.XSLFPictureShape;
import org.apache.poi.xslf.usermodel.XSLFSimpleShape;
import org.apache.poi.xslf.usermodel.XSLFSlide;
import org.apache.poi.xslf.usermodel.XSLFTable;
import org.apache.poi.xslf.usermodel.XSLFTableCell;
import org.apache.poi.xslf.usermodel.XSLFTableRow;
import org.apache.poi.xslf.usermodel.XSLFTextBox;
import org.apache.poi.xslf.usermodel.XSLFTextParagraph;
import org.apache.poi.xslf.usermodel.XSLFTextRun;
import org.apache.poi.xslf.usermodel.XSLFTextShape;

/**
 * Renders a 16:9 PPTX deck from the model's slide Markdown (sections separated by {@code ---}) or
 * from the parsed document sections as an offline fallback.
 *
 * <p>The model output contract is intentionally simple and reviewable:
 *
 * <pre>
 * ---
 * template: tech
 * theme: ocean
 * icons: true
 * illustrations: true
 * ---
 * # Deck title
 * &gt; subtitle / audience / tone
 * ---
 * ## Slide title
 * - bullet
 * - bullet
 * &gt; speaker notes
 * </pre>
 *
 * <p>The optional front matter selects one of five templates and seven themes. Request metadata
 * ({@code pptTemplate}, {@code pptTheme}, {@code pptAccent}, {@code pptIcons},
 * {@code pptIllustrations}, {@code pptAssets}) overrides the front matter, which makes the style
 * controllable from the API and from the web console. Icons and cover illustrations are generated
 * locally with Java2D; external PNG/JPEG assets can be supplied through {@code pptAssets}.
 */
public final class PptxRenderer {

    private static final int WIDTH = 960;
    private static final int HEIGHT = 540;
    private static final int MAX_CONTENT_SLIDES = 10;
    private static final Color WHITE = Color.WHITE;

    private PptxRenderer() {
    }

    public record SectionInput(String heading, List<String> bullets, String paragraph) {
        public SectionInput {
            bullets = bullets == null ? List.of() : List.copyOf(bullets);
        }
    }

    public record Rendered(byte[] bytes, String outline, List<Map<String, Object>> slides,
            int slideCount, String generator, String template, String theme, String accent,
            int iconCount, int imageCount) {
        public Rendered {
            bytes = bytes == null ? new byte[0] : bytes.clone();
            slides = slides == null ? List.of() : List.copyOf(slides);
        }
    }

    /** Legacy entry point: default design controls, accent from the old uiColor contract. */
    public static Rendered render(String title, String subtitle, String source,
            List<SectionInput> fallbackSections, String themeColor) {
        return render(title, subtitle, source, fallbackSections, Map.of(), themeColor);
    }

    /** Full entry point with request metadata design overrides. */
    public static Rendered render(String title, String subtitle, String source,
            List<SectionInput> fallbackSections, Map<String, Object> metadata, String themeColor) {
        PptxDesign.Parsed parsed = PptxDesign.parse(source, metadata, themeColor);
        PptxDesign design = parsed.design();
        Deck deck = parseDeck(title, subtitle, parsed.body(), fallbackSections);
        RenderedContent rendered = write(deck, design);
        return new Rendered(rendered.bytes(), outline(deck), slideMetadata(deck, design),
                deck.slides().size(), deck.generator(), design.template().id(),
                design.theme().id(), design.theme().primaryHex(), rendered.iconCount(),
                rendered.imageCount());
    }

    // ------------------------------------------------------------------
    // Parsing
    // ------------------------------------------------------------------

    /** Native table content of one slide (max 6 columns x 6 rows, values already trimmed). */
    private record TableData(List<String> headers, List<List<String>> rows) {
        private TableData {
            headers = headers == null ? List.of() : List.copyOf(headers);
            rows = rows == null ? List.of() : List.copyOf(rows);
        }

        private int columns() {
            return headers.size();
        }
    }

    private record Slide(String title, String subtitle, List<String> bullets, String notes,
            TableData table) {
        Slide {
            bullets = bullets == null ? List.of() : List.copyOf(bullets);
        }

        private Slide(String title, String subtitle, List<String> bullets, String notes) {
            this(title, subtitle, bullets, notes, null);
        }
    }

    private record Deck(String title, String subtitle, List<Slide> slides, String generator) {
        Deck {
            slides = slides == null ? List.of() : List.copyOf(slides);
        }
    }

    private record RenderedContent(byte[] bytes, int iconCount, int imageCount) {
    }

    private static Deck parseDeck(String fallbackTitle, String fallbackSubtitle, String source,
            List<SectionInput> fallbackSections) {
        String text = stripFence(source);
        String deckTitle = Texts.isBlank(fallbackTitle) ? null : fallbackTitle.strip();
        String deckSubtitle = Texts.isBlank(fallbackSubtitle) ? "" : fallbackSubtitle.strip();
        List<List<String>> blocks = splitBlocks(text);
        List<Slide> parsed = new ArrayList<>();
        boolean modelAuthored = blocks.size() >= 3;
        for (int i = 0; i < blocks.size(); i++) {
            List<String> block = blocks.get(i);
            ParsedBlock value = parseBlock(block);
            if (value.title().isBlank()) {
                continue;
            }
            if (i == 0 && value.bullets().isEmpty() && !value.notes().isBlank()) {
                // Cover block: "# title" + "> subtitle".
                if (deckTitle == null) {
                    deckTitle = value.title();
                }
                if (Texts.isBlank(deckSubtitle) || deckSubtitle.equals(fallbackSubtitle)) {
                    deckSubtitle = value.notes();
                }
                continue;
            }
            parsed.add(new Slide(value.title(), "", value.bullets(), value.notes(),
                    value.table()));
        }
        if (parsed.size() < 2) {
            parsed = fallbackSlides(fallbackSections);
            modelAuthored = false;
        }
        if (deckTitle == null || deckTitle.isBlank()) {
            deckTitle = firstLine(text);
        }
        if (deckTitle == null || deckTitle.isBlank()) {
            deckTitle = "AutoBot 演示文稿";
        }
        if (deckSubtitle == null) {
            deckSubtitle = "";
        }

        List<Slide> slides = new ArrayList<>();
        slides.add(new Slide(limit(deckTitle, 60), limit(deckSubtitle, 120), List.of(), ""));
        List<Slide> content = new ArrayList<>(parsed);
        if (content.size() > MAX_CONTENT_SLIDES) {
            content = new ArrayList<>(content.subList(0, MAX_CONTENT_SLIDES));
        }
        boolean hasAgenda = content.stream().anyMatch(slide -> slide.title().contains("议程")
                || slide.title().toLowerCase(Locale.ROOT).contains("agenda"));
        if (!hasAgenda && content.size() >= 3) {
            List<String> agenda = content.stream().map(Slide::title).limit(6).toList();
            slides.add(new Slide("议程", "", agenda, "先总览结构，再逐页展开关键结论。"));
        }
        slides.addAll(content);
        boolean hasClosing = !content.isEmpty() && content.get(content.size() - 1).title()
                .matches(".*(结论|下一步|Q&A|谢谢|Thank|next step|conclusion).*");
        if (!hasClosing) {
            slides.add(new Slide("结论 / 下一步", "",
                    List.of("明确本次汇报要拍板的决策", "列出下一步行动、负责人和时间点",
                            "预留 Q&A 与讨论时间"),
                    "用一句话复述核心结论，再确认决策与后续动作。"));
        }
        return new Deck(deckTitle, deckSubtitle, slides,
                modelAuthored ? "model" : "template");
    }

    private static List<Slide> fallbackSlides(List<SectionInput> sections) {
        List<Slide> slides = new ArrayList<>();
        if (sections != null) {
            for (SectionInput section : sections) {
                if (section == null || Texts.isBlank(section.heading())) {
                    continue;
                }
                List<String> bullets = new ArrayList<>(section.bullets());
                if (bullets.isEmpty() && !Texts.isBlank(section.paragraph())) {
                    bullets.addAll(sentences(section.paragraph()));
                }
                slides.add(new Slide(limit(section.heading(), 50), "",
                        limitList(bullets, 6), limit(section.paragraph(), 500)));
            }
        }
        if (slides.isEmpty()) {
            slides.add(new Slide("背景与目标", "",
                    List.of("说明为什么要做这件事", "明确目标、范围与成功标准"), ""));
            slides.add(new Slide("方案与路径", "",
                    List.of("核心方案与关键取舍", "里程碑、资源与风险"), ""));
            slides.add(new Slide("结论与下一步", "",
                    List.of("总结核心结论", "确认下一步行动"), ""));
        }
        return slides;
    }

    private record ParsedBlock(String title, List<String> bullets, String notes,
            TableData table) {
    }

    private static ParsedBlock parseBlock(List<String> lines) {
        String title = "";
        List<String> bullets = new ArrayList<>();
        List<String> notes = new ArrayList<>();
        List<String> paragraphs = new ArrayList<>();
        List<String> tableLines = new ArrayList<>();
        for (String raw : lines) {
            String line = raw.strip();
            if (line.isEmpty()) {
                continue;
            }
            if (line.matches("^#{1,4}\\s+.*")) {
                if (title.isBlank()) {
                    title = line.replaceFirst("^#{1,4}\\s+", "").strip();
                } else {
                    paragraphs.add(line.replaceFirst("^#{1,4}\\s+", "").strip());
                }
                continue;
            }
            if (line.startsWith(">")) {
                notes.add(line.substring(1).strip()
                        .replaceFirst("^(讲者备注|备注|notes?)[:：]\\s*", ""));
                continue;
            }
            if (line.matches("^[-*+]\\s+.*")) {
                bullets.add(line.replaceFirst("^[-*+]\\s+", "").strip());
                continue;
            }
            if (line.matches("^\\d+[.)]\\s+.*")) {
                bullets.add(line.replaceFirst("^\\d+[.)]\\s+", "").strip());
                continue;
            }
            if (line.matches("^-{3,}$") || line.matches("^\\*{3,}$")) {
                continue;
            }
            if (line.startsWith("|") && line.endsWith("|") && line.length() > 2) {
                tableLines.add(line);
                continue;
            }
            paragraphs.add(line);
        }
        if (bullets.isEmpty() && !paragraphs.isEmpty()) {
            bullets.addAll(sentences(String.join(" ", paragraphs)));
        }
        String note = String.join(" ", notes).strip();
        return new ParsedBlock(title.strip(), limitList(bullets, 6), limit(note, 800),
                parseTable(tableLines));
    }

    /**
     * Parses a Markdown table into a native PPTX table. A table slide is often the only way a
     * business deck carries real numbers, so the renderer keeps it editable instead of drawing
     * text placeholders. Malformed or tiny tables fall back to the bullet layout.
     */
    private static TableData parseTable(List<String> lines) {
        if (lines.size() < 3) {
            return null;
        }
        List<List<String>> rows = new ArrayList<>();
        for (String line : lines) {
            String body = line.strip();
            if (body.startsWith("|")) {
                body = body.substring(1);
            }
            if (body.endsWith("|")) {
                body = body.substring(0, body.length() - 1);
            }
            List<String> cells = new ArrayList<>();
            for (String cell : body.split("\\|", -1)) {
                cells.add(limit(cell.strip(), 60));
            }
            rows.add(cells);
        }
        if (rows.size() < 2) {
            return null;
        }
        List<String> headers = new ArrayList<>(rows.get(0));
        rows = new ArrayList<>(rows.subList(1, rows.size()));
        rows.removeIf(cells -> !cells.isEmpty()
                && cells.stream().allMatch(cell -> cell.matches(":?-{2,}:?")));
        if (headers.size() < 2 || rows.isEmpty()) {
            return null;
        }
        int columns = Math.min(6, headers.size());
        headers = new ArrayList<>(headers.subList(0, columns));
        List<List<String>> normalized = new ArrayList<>();
        for (List<String> row : rows) {
            List<String> values = new ArrayList<>();
            for (int i = 0; i < columns; i++) {
                values.add(i < row.size() ? row.get(i) : "");
            }
            normalized.add(List.copyOf(values));
            if (normalized.size() >= 6) {
                break;
            }
        }
        return new TableData(headers, normalized);
    }

    private static List<List<String>> splitBlocks(String text) {
        List<List<String>> blocks = new ArrayList<>();
        List<String> current = new ArrayList<>();
        for (String line : text.split("\\R")) {
            if (line.strip().matches("^---+$")) {
                if (!current.isEmpty()) {
                    blocks.add(current);
                    current = new ArrayList<>();
                }
                continue;
            }
            current.add(line);
        }
        if (!current.isEmpty()) {
            blocks.add(current);
        }
        if (blocks.isEmpty()) {
            blocks.add(List.of());
        }
        return blocks;
    }

    private static List<String> sentences(String paragraph) {
        List<String> result = new ArrayList<>();
        for (String raw : paragraph.split("[。！？!?；;\\n]")) {
            String value = raw.strip();
            if (!value.isBlank()) {
                result.add(limit(value, 120));
            }
            if (result.size() >= 6) {
                break;
            }
        }
        return result;
    }

    private static String stripFence(String source) {
        String text = source == null ? "" : source.strip();
        if (text.startsWith("```") || text.startsWith("~~~")) {
            int newline = text.indexOf('\n');
            if (newline > 0) {
                text = text.substring(newline + 1).strip();
            }
        }
        if (text.endsWith("```")) {
            text = text.substring(0, text.length() - 3).strip();
        } else if (text.endsWith("~~~")) {
            text = text.substring(0, text.length() - 3).strip();
        }
        return text;
    }

    private static String firstLine(String text) {
        for (String line : text.split("\\R")) {
            String value = line.strip().replaceFirst("^#{1,4}\\s*", "");
            if (!value.isBlank() && !value.matches("^[-*+>\\s]+$")) {
                return limit(value, 80);
            }
        }
        return null;
    }

    private static List<String> limitList(List<String> values, int max) {
        if (values == null) {
            return List.of();
        }
        return values.stream().filter(value -> !Texts.isBlank(value))
                .map(value -> limit(value, 150)).limit(max).toList();
    }

    private static String limit(String value, int max) {
        return Texts.truncate(value == null ? "" : value.strip(), max);
    }

    // ------------------------------------------------------------------
    // Rendering
    // ------------------------------------------------------------------

    private static RenderedContent write(Deck deck, PptxDesign design) {
        try (XMLSlideShow ppt = new XMLSlideShow();
                ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            ppt.setPageSize(new Dimension(WIDTH, HEIGHT));
            RenderStats stats = new RenderStats();
            for (int i = 0; i < deck.slides().size(); i++) {
                Slide slideModel = deck.slides().get(i);
                XSLFSlide slide = ppt.createSlide();
                if (i == 0) {
                    renderCover(ppt, slide, slideModel, design, stats);
                } else if (i == deck.slides().size() - 1 && isClosing(slideModel)) {
                    renderClosing(ppt, slide, slideModel, design, stats);
                } else {
                    renderContent(ppt, slide, slideModel, design, i + 1, stats);
                }
                applyNotes(ppt, slide, slideModel.notes());
            }
            ppt.write(out);
            return new RenderedContent(out.toByteArray(), stats.icons, stats.images);
        } catch (Exception error) {
            throw new IllegalStateException("Unable to render PPTX: " + error.getMessage(), error);
        }
    }

    private static final class RenderStats {
        private int icons;
        private int images;
    }

    private static boolean isClosing(Slide slide) {
        return slide.title().matches(".*(结论|下一步|Q&A|谢谢|Thank|next step|conclusion).*");
    }

    // ------------------------------------------------------------------
    // Cover
    // ------------------------------------------------------------------

    private static void renderCover(XMLSlideShow ppt, XSLFSlide slide, Slide model,
            PptxDesign design, RenderStats stats) {
        PptTheme theme = design.theme();
        slide.getBackground().setFillColor(theme.primary());
        boolean hasCustom = addBackground(ppt, slide, design, "cover", true, stats);
        boolean darkCover = design.template() == PptTemplate.AURORA
                || design.template() == PptTemplate.TECH
                || design.template() == PptTemplate.CREATIVE;
        Color titleColor = darkCover ? WHITE : theme.ink();
        Color subtitleColor = darkCover ? new Color(255, 255, 255, 215) : theme.muted();
        if (!hasCustom && !design.illustrations()) {
            slide.getBackground().setFillColor(darkCover ? theme.primary() : theme.background());
        }

        switch (design.template()) {
            case EXECUTIVE, EDITORIAL -> {
                addAccentBar(slide, 0, 0, 14, HEIGHT, theme.primary());
                XSLFTextBox label = box(slide, 70, 58, 500, 26);
                text(label, design.template() == PptTemplate.EDITORIAL ? "AUTOBOT · EDITORIAL"
                        : "AUTOBOT · PRESENTATION", 11, theme.primary(), true, TextAlign.LEFT);
                XSLFTextBox title = box(slide, 68, 118, 700, 160);
                text(title, model.title(), design.template() == PptTemplate.EDITORIAL ? 46 : 42,
                        titleColor, true, TextAlign.LEFT);
                addLine(slide, 70, 300, 300, 3, theme.primary());
                if (!Texts.isBlank(model.subtitle())) {
                    XSLFTextBox subtitle = box(slide, 70, 326, 680, 56);
                    text(subtitle, model.subtitle(), 16, subtitleColor, false, TextAlign.LEFT);
                }
                footer(slide, "AUTOBOT · " + design.template().label().toUpperCase(Locale.ROOT),
                        theme, darkCover);
                addIcon(ppt, slide, design, "spark", 800, 110, 104, stats);
            }
            case TECH -> {
                XSLFTextBox label = box(slide, 72, 54, 420, 24);
                text(label, "AUTOBOT / TECH BRIEF", 11, theme.secondary(), true, TextAlign.LEFT);
                XSLFTextBox title = box(slide, 70, 96, 760, 150);
                text(title, model.title(), 42, WHITE, true, TextAlign.LEFT);
                if (!Texts.isBlank(model.subtitle())) {
                    XSLFTextBox subtitle = box(slide, 72, 262, 700, 60);
                    text(subtitle, model.subtitle(), 16, new Color(203, 213, 225), false,
                            TextAlign.LEFT);
                }
                addLine(slide, 72, 340, 240, 4, theme.secondary());
                footer(slide, "AUTOBOT · SECURE DECK", theme, true);
                addIcon(ppt, slide, design, "spark", 790, 320, 92, stats);
            }
            case CREATIVE -> {
                XSLFTextBox title = box(slide, 70, 126, 560, 180);
                text(title, model.title(), 44, WHITE, true, TextAlign.LEFT);
                if (!Texts.isBlank(model.subtitle())) {
                    XSLFTextBox subtitle = box(slide, 72, 318, 520, 70);
                    text(subtitle, model.subtitle(), 17, new Color(255, 255, 255, 220), false,
                            TextAlign.LEFT);
                }
                footer(slide, "AUTOBOT · CREATIVE", theme, true);
                addIcon(ppt, slide, design, "spark", 760, 360, 118, stats);
            }
            default -> {
                XSLFTextBox title = box(slide, 72, 146, 700, 150);
                text(title, model.title(), 42, WHITE, true, TextAlign.LEFT);
                if (!Texts.isBlank(model.subtitle())) {
                    XSLFTextBox subtitle = box(slide, 72, 306, 660, 62);
                    text(subtitle, model.subtitle(), 17, new Color(255, 255, 255, 220), false,
                            TextAlign.LEFT);
                }
                addLine(slide, 72, 388, 128, 5, WHITE);
                footer(slide, "AUTOBOT · AI GENERATED DECK", theme, true);
                addIcon(ppt, slide, design, "spark", 782, 150, 108, stats);
            }
        }
    }

    // ------------------------------------------------------------------
    // Content
    // ------------------------------------------------------------------

    private static void renderContent(XMLSlideShow ppt, XSLFSlide slide, Slide model,
            PptxDesign design, int number, RenderStats stats) {
        PptTheme theme = design.theme();
        slide.getBackground().setFillColor(theme.background());
        PptxDesign.Asset asset = design.assetFor("slide", model.title());
        if (model.table() != null) {
            contentTable(slide, model, design, number);
        } else {
            switch (design.template()) {
                case EXECUTIVE -> contentExecutive(ppt, slide, model, design, number, asset, stats);
                case TECH -> contentTech(ppt, slide, model, design, number, asset, stats);
                case EDITORIAL -> contentEditorial(ppt, slide, model, design, number, asset, stats);
                case CREATIVE -> contentCreative(ppt, slide, model, design, number, asset, stats);
                default -> contentAurora(ppt, slide, model, design, number, asset, stats);
            }
        }
        footer(slide, "AUTOBOT · " + number, theme, false);
    }

    /**
     * Table slide: keeps the template ink/background but replaces the bullet body with a native,
     * editable PowerPoint table (header row + alternating rows). This is the layout for numbers,
     * comparisons and milestones, where bullets cannot carry the data.
     */
    private static void contentTable(XSLFSlide slide, Slide model, PptxDesign design, int number) {
        PptTheme theme = design.theme();
        addAccentBar(slide, 56, 28, 64, 6, theme.primary());
        label(slide, 56, 42, "DATA · SECTION " + String.format("%02d", number), theme);
        XSLFTextBox title = box(slide, 56, 68, 848, 46);
        text(title, limit(model.title(), 60), 27, theme.ink(), true, TextAlign.LEFT);
        addLine(slide, 56, 118, 848, 1, theme.line());
        double height = Math.min(330, 42 + model.table().rows().size() * 34);
        renderTable(slide, model.table(), theme, 56, 136, 848, height);
        if (!model.bullets().isEmpty()) {
            XSLFTextBox note = box(slide, 56, 470, 848, 28);
            text(note, limit(String.join(" · ", model.bullets()), 140), 11, theme.muted(),
                    false, TextAlign.LEFT);
        }
    }

    private static void renderTable(XSLFSlide slide, TableData table, PptTheme theme,
            double x, double y, double width, double height) {
        XSLFTable shape = slide.createTable();
        shape.setAnchor(new Rectangle2D.Double(x, y, width, height));
        XSLFTableRow headerRow = shape.addRow();
        headerRow.setHeight(38);
        for (String header : table.headers()) {
            XSLFTableCell cell = headerRow.addCell();
            styleCell(cell, header, theme, true);
        }
        // Column widths can only be set once the table grid exists (i.e. after the first cells).
        double columnWidth = width / Math.max(1, table.columns());
        for (int i = 0; i < table.columns(); i++) {
            shape.setColumnWidth(i, columnWidth);
        }
        boolean alternate = false;
        for (List<String> row : table.rows()) {
            XSLFTableRow tableRow = shape.addRow();
            tableRow.setHeight(32);
            for (String value : row) {
                XSLFTableCell cell = tableRow.addCell();
                styleCell(cell, value, theme, false);
                cell.setFillColor(alternate ? theme.surface() : Color.WHITE);
            }
            alternate = !alternate;
        }
    }

    private static void styleCell(XSLFTableCell cell, String value, PptTheme theme,
            boolean header) {
        cell.setText(value == null ? "" : value);
        cell.setFillColor(header ? theme.primary() : Color.WHITE);
        cell.setTopInset(4);
        cell.setBottomInset(4);
        cell.setLeftInset(8);
        cell.setRightInset(8);
        cell.setVerticalAlignment(VerticalAlignment.MIDDLE);
        if (!cell.getTextParagraphs().isEmpty()
                && !cell.getTextParagraphs().get(0).getTextRuns().isEmpty()) {
            XSLFTextRun run = cell.getTextParagraphs().get(0).getTextRuns().get(0);
            run.setFontSize(header ? 13d : 12d);
            run.setFontColor(header ? Color.WHITE : theme.ink());
            run.setBold(header);
        }
    }

    private static void contentAurora(XMLSlideShow ppt, XSLFSlide slide, Slide model,
            PptxDesign design, int number, PptxDesign.Asset asset, RenderStats stats) {
        PptTheme theme = design.theme();
        addAccentBar(slide, 56, 28, 64, 6, theme.primary());
        label(slide, 56, 42, "SECTION " + String.format("%02d", number), theme);
        XSLFTextBox title = box(slide, 56, 68, 700, 50);
        text(title, limit(model.title(), 60), 27, theme.ink(), true, TextAlign.LEFT);
        addLine(slide, 56, 124, 848, 1, theme.line());
        XSLFAutoShape card = shape(slide, ShapeType.ROUND_RECT, 56, 144, 848, 326,
                theme.surface(), theme.line());
        card.setLineWidth(1.0);
        int bodyWidth = asset == null ? 760 : 500;
        XSLFTextBox body = box(slide, 84, 168, bodyWidth, 278);
        bullets(body, model.bullets(), theme, 18);
        if (asset != null) {
            addAsset(ppt, slide, asset, 650, 178, 226, 252, stats);
        }
        addIcon(ppt, slide, design, PptxIconLibrary.iconForTitle(model.title()), 812, 56, 48,
                stats);
    }

    private static void contentExecutive(XMLSlideShow ppt, XSLFSlide slide, Slide model,
            PptxDesign design, int number, PptxDesign.Asset asset, RenderStats stats) {
        PptTheme theme = design.theme();
        slide.getBackground().setFillColor(theme.surface());
        XSLFAutoShape tint = shape(slide, ShapeType.ELLIPSE, 700, -110, 360, 360,
                theme.softPrimary(94), null);
        tint.setLineColor(new Color(0, 0, 0, 0));
        addAccentBar(slide, 0, 0, 10, HEIGHT, theme.primary());
        XSLFTextBox numberBox = box(slide, 64, 42, 80, 34);
        text(numberBox, String.format("%02d", number), 24, theme.primary(), true, TextAlign.LEFT);
        XSLFTextBox title = box(slide, 126, 40, 660, 44);
        text(title, limit(model.title(), 60), 26, theme.ink(), true, TextAlign.LEFT);
        addLine(slide, 64, 100, 832, 1, theme.line());
        XSLFTextBox body = box(slide, asset == null ? 72 : 72, 126,
                asset == null ? 790 : 500, 320);
        bullets(body, model.bullets(), theme, 18);
        if (asset != null) {
            addAsset(ppt, slide, asset, 620, 140, 250, 270, stats);
        }
        addIcon(ppt, slide, design, PptxIconLibrary.iconForTitle(model.title()), 816, 42, 44,
                stats);
    }

    private static void contentTech(XMLSlideShow ppt, XSLFSlide slide, Slide model,
            PptxDesign design, int number, PptxDesign.Asset asset, RenderStats stats) {
        PptTheme theme = design.theme();
        slide.getBackground().setFillColor(theme.background());
        XSLFAutoShape header = shape(slide, ShapeType.RECT, 0, 0, WIDTH, 138,
                new Color(8, 15, 30), null);
        header.setLineColor(new Color(0, 0, 0, 0));
        XSLFAutoShape glow = shape(slide, ShapeType.ELLIPSE, 780, -70, 250, 250,
                theme.softPrimary(55), null);
        glow.setLineColor(new Color(0, 0, 0, 0));
        XSLFTextBox label = box(slide, 64, 28, 400, 22);
        text(label, "SECTION " + String.format("%02d", number), 10, theme.secondary(), true,
                TextAlign.LEFT);
        XSLFTextBox title = box(slide, 64, 52, 700, 50);
        text(title, limit(model.title(), 60), 26, WHITE, true, TextAlign.LEFT);
        addLine(slide, 64, 110, 400, 3, theme.secondary());
        int bodyWidth = asset == null ? 790 : 520;
        XSLFTextBox body = box(slide, 64, 170, bodyWidth, 280);
        bullets(body, model.bullets(), theme, 18);
        if (asset != null) {
            addAsset(ppt, slide, asset, 620, 170, 260, 260, stats);
        }
        addIcon(ppt, slide, design, PptxIconLibrary.iconForTitle(model.title()), 816, 46, 46,
                stats);
    }

    private static void contentEditorial(XMLSlideShow ppt, XSLFSlide slide, Slide model,
            PptxDesign design, int number, PptxDesign.Asset asset, RenderStats stats) {
        PptTheme theme = design.theme();
        slide.getBackground().setFillColor(new Color(250, 246, 238));
        XSLFTextBox numberBox = box(slide, 58, 34, 110, 70);
        text(numberBox, String.format("%02d", number), 46, theme.softPrimary(72), true,
                TextAlign.LEFT);
        XSLFTextBox title = box(slide, 166, 48, 700, 70);
        text(title, limit(model.title(), 60), 30, theme.ink(), true, TextAlign.LEFT);
        addLine(slide, 166, 126, 700, 1, theme.line());
        XSLFTextBox body = box(slide, 166, 152, asset == null ? 660 : 470, 300);
        bullets(body, model.bullets(), theme, 19);
        if (asset != null) {
            addAsset(ppt, slide, asset, 660, 160, 232, 260, stats);
        }
        addAccentBar(slide, 166, 126, 90, 3, theme.primary());
        addIcon(ppt, slide, design, PptxIconLibrary.iconForTitle(model.title()), 64, 136, 64,
                stats);
    }

    private static void contentCreative(XMLSlideShow ppt, XSLFSlide slide, Slide model,
            PptxDesign design, int number, PptxDesign.Asset asset, RenderStats stats) {
        PptTheme theme = design.theme();
        slide.getBackground().setFillColor(theme.background());
        Color panel = number % 2 == 0 ? theme.secondary() : theme.primary();
        XSLFAutoShape block = shape(slide, ShapeType.RECT, 0, 0, 252, HEIGHT, panel, null);
        block.setLineColor(new Color(0, 0, 0, 0));
        XSLFAutoShape circle = shape(slide, ShapeType.ELLIPSE, -70, 300, 260, 260,
                new Color(255, 255, 255, 36), null);
        circle.setLineColor(new Color(0, 0, 0, 0));
        XSLFTextBox numberBox = box(slide, 46, 46, 160, 64);
        text(numberBox, String.format("%02d", number), 38, WHITE, true, TextAlign.LEFT);
        XSLFTextBox title = box(slide, 296, 58, 610, 66);
        text(title, limit(model.title(), 60), 28, theme.ink(), true, TextAlign.LEFT);
        addAccentBar(slide, 296, 128, 80, 5, theme.primary());
        XSLFTextBox body = box(slide, 296, 154, asset == null ? 590 : 420, 290);
        bullets(body, model.bullets(), theme, 18);
        if (asset != null) {
            addAsset(ppt, slide, asset, 720, 160, 190, 260, stats);
        }
        addIcon(ppt, slide, design, PptxIconLibrary.iconForTitle(model.title()), 92, 210, 88,
                stats);
    }

    // ------------------------------------------------------------------
    // Closing
    // ------------------------------------------------------------------

    private static void renderClosing(XMLSlideShow ppt, XSLFSlide slide, Slide model,
            PptxDesign design, RenderStats stats) {
        PptTheme theme = design.theme();
        slide.getBackground().setFillColor(theme.background());
        boolean hasCustom = addBackground(ppt, slide, design, "closing", false, stats);
        boolean dark = design.template() == PptTemplate.AURORA
                || design.template() == PptTemplate.TECH
                || design.template() == PptTemplate.CREATIVE;
        Color titleColor = dark ? WHITE : theme.ink();
        Color bodyColor = dark ? new Color(255, 255, 255, 220) : theme.muted();
        if (!hasCustom && !design.illustrations()) {
            slide.getBackground().setFillColor(dark ? theme.primary() : theme.background());
        }
        XSLFTextBox title = box(slide, 72, 96, 680, 90);
        text(title, limit(model.title(), 60), 36, titleColor, true, TextAlign.LEFT);
        XSLFTextBox body = box(slide, 72, 210, 650, 220);
        bullets(body, model.bullets(), theme, 19, dark);
        addIcon(ppt, slide, design, "flag", 790, 110, 92, stats);
        footer(slide, "AUTOBOT · THANK YOU", theme, dark);
    }

    // ------------------------------------------------------------------
    // Shared drawing helpers
    // ------------------------------------------------------------------

    private static boolean addBackground(XMLSlideShow ppt, XSLFSlide slide, PptxDesign design,
            String key, boolean cover, RenderStats stats) {
        PptxDesign.Asset asset = design.assetFor(key, null);
        if (asset == null && !design.illustrations()) {
            return false;
        }
        byte[] bytes = asset == null
                ? PptxIconLibrary.illustration(design.theme(), design.template(), WIDTH, HEIGHT,
                        cover)
                : asset.bytes();
        String extension = asset == null ? "png" : asset.extension();
        addPicture(ppt, slide, bytes, extension, new Rectangle2D.Double(0, 0, WIDTH, HEIGHT));
        stats.images++;
        return true;
    }

    private static void addPicture(XMLSlideShow ppt, XSLFSlide slide, byte[] bytes,
            String extension, Rectangle2D anchor) {
        PictureType type = "jpg".equalsIgnoreCase(extension) ? PictureType.JPEG
                : PictureType.PNG;
        PictureData data = ppt.addPicture(bytes, type);
        XSLFPictureShape picture = slide.createPicture(data);
        picture.setAnchor(anchor);
        picture.setLineColor(new Color(0, 0, 0, 0));
    }

    private static void addAsset(XMLSlideShow ppt, XSLFSlide slide, PptxDesign.Asset asset,
            double x, double y, double width, double height, RenderStats stats) {
        if (asset == null || !asset.valid()) {
            return;
        }
        double[] fit = fit(asset.bytes(), x, y, width, height);
        addPicture(ppt, slide, asset.bytes(), asset.extension(),
                new Rectangle2D.Double(fit[0], fit[1], fit[2], fit[3]));
        stats.images++;
    }

    private static double[] fit(byte[] bytes, double x, double y, double width, double height) {
        try {
            BufferedImage image = ImageIO.read(new ByteArrayInputStream(bytes));
            if (image == null || image.getWidth() <= 0 || image.getHeight() <= 0) {
                return new double[]{x, y, width, height};
            }
            double ratio = Math.min(width / image.getWidth(), height / image.getHeight());
            double w = image.getWidth() * ratio;
            double h = image.getHeight() * ratio;
            return new double[]{x + (width - w) / 2, y + (height - h) / 2, w, h};
        } catch (Exception ignored) {
            return new double[]{x, y, width, height};
        }
    }

    private static void addIcon(XMLSlideShow ppt, XSLFSlide slide, PptxDesign design,
            String icon, double x, double y, double size, RenderStats stats) {
        if (!design.icons()) {
            return;
        }
        byte[] png = PptxIconLibrary.iconPng(icon, design.theme().primary(), 256);
        addPicture(ppt, slide, png, "png", new Rectangle2D.Double(x, y, size, size));
        stats.icons++;
    }

    private static void label(XSLFSlide slide, double x, double y, String value,
            PptTheme theme) {
        XSLFTextBox label = box(slide, x, y, 420, 20);
        text(label, value, 10, theme.primary(), true, TextAlign.LEFT);
    }

    private static void bullets(XSLFTextBox box, List<String> bullets, PptTheme theme,
            double size) {
        bullets(box, bullets, theme, size, false);
    }

    private static void bullets(XSLFTextBox box, List<String> bullets, PptTheme theme,
            double size, boolean dark) {
        Color color = dark ? new Color(255, 255, 255, 225) : new Color(51, 65, 85);
        if (bullets == null || bullets.isEmpty()) {
            text(box, "本页要点待补充。", size, theme.muted(), false, TextAlign.LEFT);
            return;
        }
        for (String bullet : bullets) {
            XSLFTextParagraph paragraph = box.addNewTextParagraph();
            paragraph.setBullet(true);
            paragraph.setBulletCharacter("•");
            paragraph.setIndent(0.0);
            paragraph.setSpaceAfter(size * 0.65);
            paragraph.setLeftMargin(18.0);
            XSLFTextRun run = paragraph.addNewTextRun();
            run.setText(limit(bullet, 150));
            run.setFontFamily("Microsoft YaHei");
            run.setFontSize(size);
            run.setFontColor(color);
        }
    }

    private static XSLFAutoShape shape(XSLFSlide slide, ShapeType type, double x, double y,
            double width, double height, Color fill, Color line) {
        XSLFAutoShape shape = slide.createAutoShape();
        shape.setShapeType(type);
        shape.setAnchor(new Rectangle2D.Double(x, y, width, height));
        if (fill != null) {
            shape.setFillColor(fill);
        }
        if (line != null) {
            shape.setLineColor(line);
        }
        return shape;
    }

    private static void addAccentBar(XSLFSlide slide, double x, double y, double width,
            double height, Color color) {
        XSLFAutoShape bar = shape(slide, ShapeType.ROUND_RECT, x, y, width, height, color, null);
        bar.setLineColor(new Color(0, 0, 0, 0));
    }

    private static void addLine(XSLFSlide slide, double x, double y, double width, double height,
            Color color) {
        XSLFAutoShape line = shape(slide, ShapeType.RECT, x, y, width, height, color, null);
        line.setLineColor(new Color(0, 0, 0, 0));
    }

    private static void footer(XSLFSlide slide, String value, PptTheme theme, boolean dark) {
        XSLFTextBox footer = box(slide, 64, 500, 700, 20);
        text(footer, value, 9, dark ? new Color(255, 255, 255, 170) : theme.muted(), false,
                TextAlign.LEFT);
    }

    private static XSLFTextBox box(XSLFSlide slide, double x, double y, double w, double h) {
        XSLFTextBox box = slide.createTextBox();
        box.setAnchor(new Rectangle2D.Double(x, y, w, h));
        box.setWordWrap(true);
        return box;
    }

    private static void text(XSLFTextBox box, String value, double size, Color color,
            boolean bold, TextAlign align) {
        XSLFTextParagraph paragraph = box.addNewTextParagraph();
        paragraph.setTextAlign(align);
        XSLFTextRun run = paragraph.addNewTextRun();
        run.setText(value == null ? "" : value);
        run.setFontFamily("Microsoft YaHei");
        run.setFontSize(size);
        run.setBold(bold);
        run.setFontColor(color);
    }

    /** Writes the speaker notes into the real PowerPoint notes page. */
    private static void applyNotes(XMLSlideShow ppt, XSLFSlide slide, String notes) {
        if (Texts.isBlank(notes)) {
            return;
        }
        try {
            XSLFNotes notesSlide = ppt.getNotesSlide(slide);
            if (notesSlide == null) {
                return;
            }
            XSLFSimpleShape placeholder = notesSlide.getPlaceholder(Placeholder.BODY);
            if (placeholder instanceof XSLFTextShape textShape) {
                textShape.clearText();
                XSLFTextParagraph paragraph = textShape.addNewTextParagraph();
                XSLFTextRun run = paragraph.addNewTextRun();
                run.setText(notes);
                run.setFontFamily("Microsoft YaHei");
                run.setFontSize(12.0);
            }
        } catch (RuntimeException ignored) {
            // Notes are best effort; the slide itself must still be generated.
        }
    }

    private static List<Map<String, Object>> slideMetadata(Deck deck, PptxDesign design) {
        List<Map<String, Object>> slides = new ArrayList<>();
        for (Slide slide : deck.slides()) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("title", slide.title());
            item.put("bullets", slide.bullets());
            if (design.icons()) {
                item.put("icon", PptxIconLibrary.iconForTitle(slide.title()));
            }
            if (design.assetFor("slide", slide.title()) != null) {
                item.put("image", true);
            }
            if (!Texts.isBlank(slide.notes())) {
                item.put("notes", limit(slide.notes(), 500));
            }
            if (slide.table() != null) {
                Map<String, Object> tableInfo = new LinkedHashMap<>();
                tableInfo.put("columns", slide.table().columns());
                tableInfo.put("rows", slide.table().rows().size());
                item.put("table", tableInfo);
            }
            slides.add(item);
        }
        return slides;
    }

    private static String outline(Deck deck) {
        StringBuilder builder = new StringBuilder("# ").append(deck.title()).append("\n\n");
        if (!Texts.isBlank(deck.subtitle())) {
            builder.append("> ").append(deck.subtitle()).append("\n\n");
        }
        for (Slide slide : deck.slides()) {
            builder.append("---\n\n## ").append(slide.title()).append("\n\n");
            for (String bullet : slide.bullets()) {
                builder.append("- ").append(bullet).append('\n');
            }
            if (!slide.bullets().isEmpty()) {
                builder.append('\n');
            }
            if (slide.table() != null) {
                builder.append("| ").append(String.join(" | ", slide.table().headers()))
                        .append(" |\n");
                builder.append("|").append(" --- |".repeat(slide.table().columns()))
                        .append('\n');
                for (List<String> row : slide.table().rows()) {
                    builder.append("| ").append(String.join(" | ", row)).append(" |\n");
                }
                builder.append('\n');
            }
            if (!Texts.isBlank(slide.notes())) {
                builder.append("> ").append(slide.notes()).append("\n\n");
            }
        }
        return builder.toString().strip();
    }
}
