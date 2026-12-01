package com.example.grokbot.deliverable.generator;

import com.example.grokbot.common.util.Texts;
import com.example.grokbot.deliverable.DeliverableDocument;
import com.example.grokbot.deliverable.DeliverableFormat;
import com.example.grokbot.deliverable.DeliverableGenerator;
import com.example.grokbot.deliverable.DeliverableRequest;
import com.example.grokbot.deliverable.architecture.ArchitectureDocument;
import com.example.grokbot.deliverable.mindmap.MindMapCodec;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Mono;

/**
 * Deterministic, offline deliverable generator.
 *
 * <p>It parses Markdown-ish agent output into a document model (title, sections, bullets) and
 * renders one of four valid formats. If the agent already produced valid target markup (for
 * example a real draw.io mxfile or Excalidraw JSON) it is preserved; otherwise a clean template is
 * generated. This guarantees the platform can always deliver a downloadable artifact, even when no
 * LLM key is configured.
 */
@Component
public class TemplateDeliverableGenerator implements DeliverableGenerator {

    private static final DateTimeFormatter TIMESTAMP =
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm 'UTC'").withZone(ZoneOffset.UTC);
    private static final ObjectMapper JSON = com.example.grokbot.common.util.JsonUtils.mapper();
    private static final int MAX_SECTIONS = 10;
    private static final int MAX_BULLETS = 6;
    private static final String FENCE = "```";

    @Override
    public Mono<DeliverableDocument> generate(DeliverableRequest request) {
        return Mono.fromSupplier(() -> render(request));
    }

    private DeliverableDocument render(DeliverableRequest request) {
        DeliverableFormat format = request.format() == null
                ? DeliverableFormat.MARKDOWN : request.format();
        String source = unwrapCodeFence(request.effectiveSource());
        DocumentModel model = parse(request, source, format);
        byte[] binary = null;
        String content;
        String generator = null;
        List<Map<String, Object>> slides = null;
        String pptTemplate = null;
        String pptTheme = null;
        String pptAccent = null;
        int pptIcons = 0;
        int pptImages = 0;
        if (format == DeliverableFormat.PPTX) {
            List<PptxRenderer.SectionInput> sections = model.sections().stream()
                    .map(section -> new PptxRenderer.SectionInput(section.heading(),
                            section.bullets(), section.paragraph()))
                    .toList();
            PptxRenderer.Rendered rendered = PptxRenderer.render(model.title(), model.subtitle(),
                    source, sections, request.metadata(), themeColor(request));
            binary = rendered.bytes();
            content = rendered.outline();
            generator = rendered.generator();
            slides = rendered.slides();
            pptTemplate = rendered.template();
            pptTheme = rendered.theme();
            pptAccent = rendered.accent();
            pptIcons = rendered.iconCount();
            pptImages = rendered.imageCount();
        } else {
            content = switch (format) {
                case HTML -> renderHtml(model, request, source);
                case MARKDOWN -> renderMarkdown(model, request);
                case MINDMAP -> renderMindmap(model, request, source);
                case ARCHITECTURE -> renderArchitecture(model, request, source);
                case DRAWIO -> renderDrawio(model, request, source);
                case EXCALIDRAW -> renderExcalidraw(model, request, source);
                case MERMAID -> renderMermaid(model, request, source);
                case OPEN_DESIGN -> renderOpenDesign(model, request, source);
                case SVG -> renderSvg(model, request, source);
                case PPTX -> throw new IllegalStateException("PPTX must use the binary renderer");
            };
        }
        Map<String, Object> metadata = new LinkedHashMap<>(request.metadata());
        // Binary assets are consumed by the renderer and must not be persisted in artifact metadata.
        metadata.remove("pptAssets");
        metadata.remove("ppt");
        metadata.put("deliverableFormat", format.id());
        metadata.put("generator", generator != null ? generator
                : (isModelAuthored(format, source) ? "model" : "template"));
        metadata.put("title", model.title());
        metadata.put("sections", model.sections().size());
        if (slides != null) {
            metadata.put("slides", slides);
            metadata.put("slideCount", slides.size());
        }
        if (format == DeliverableFormat.PPTX && binary != null) {
            metadata.put("pptTemplate", pptTemplate);
            metadata.put("pptTheme", pptTheme);
            metadata.put("pptAccent", pptAccent);
            metadata.put("pptIconCount", pptIcons);
            metadata.put("pptImageCount", pptImages);
        }
        return new DeliverableDocument(format, format.fileName(Texts.slug(model.title())),
                format.mimeType(), content, binary, model.title(), metadata);
    }

    private String themeColor(DeliverableRequest request) {
        Object value = request.metadata().get("uiColor");
        String color = value == null ? "" : String.valueOf(value);
        return color.matches("^#[0-9a-fA-F]{6}$") ? color : null;
    }

    // ------------------------------------------------------------------
    // Parsing
    // ------------------------------------------------------------------

    record Section(String heading, List<String> bullets, String paragraph) {
        Section {
            bullets = bullets == null ? List.of() : List.copyOf(bullets);
        }
    }

    record DocumentModel(String title, String subtitle, List<Section> sections,
            List<String> takeaways) {
    }

    private DocumentModel parse(DeliverableRequest request, String source,
            DeliverableFormat format) {
        String text = source == null ? "" : source.replace("\r\n", "\n").replace('\r', '\n');
        boolean boilerplate = isDeterministicBoilerplate(text);
        String title = cleanTitle(request.title());
        String subtitle = request.prompt() == null ? "" : request.prompt().strip();
        List<Section> sections = new ArrayList<>();
        List<String> takeaways = new ArrayList<>();

        if (!boilerplate) {
            String currentHeading = null;
            List<String> currentBullets = new ArrayList<>();
            StringBuilder currentParagraph = new StringBuilder();
            boolean inCode = false;
            for (String rawLine : text.split("\n", -1)) {
                String line = rawLine.strip();
                if (line.startsWith(FENCE)) {
                    inCode = !inCode;
                    continue;
                }
                if (inCode) {
                    continue;
                }
                if (line.isEmpty()) {
                    currentParagraph.append('\n');
                    continue;
                }
                if (line.matches("^#{1,6}\\s+.*")) {
                    flushSection(sections, currentHeading, currentBullets, currentParagraph);
                    String heading = line.replaceFirst("^#{1,6}\\s+", "").strip();
                    if (title == null && sections.isEmpty()) {
                        title = cleanTitle(heading);
                    }
                    currentHeading = heading;
                    currentBullets = new ArrayList<>();
                    currentParagraph = new StringBuilder();
                    continue;
                }
                if (line.matches("^[-*+]\\s+.*")) {
                    currentBullets.add(line.replaceFirst("^[-*+]\\s+", "").strip());
                    continue;
                }
                if (line.matches("^\\d+[.)]\\s+.*")) {
                    currentBullets.add(line.replaceFirst("^\\d+[.)]\\s+", "").strip());
                    continue;
                }
                if (line.startsWith(">")) {
                    currentParagraph.append(line.substring(1).strip()).append(' ');
                    continue;
                }
                currentParagraph.append(line).append(' ');
            }
            flushSection(sections, currentHeading, currentBullets, currentParagraph);
        }

        if (title == null || title.isBlank()) {
            title = extractFormatTitle(text, format);
        }
        if (title == null || title.isBlank()) {
            title = firstMeaningfulLine(boilerplate ? subtitle : text);
        }
        if (title == null || title.isBlank()) {
            title = firstMeaningfulLine(subtitle);
        }
        if (title == null || title.isBlank()) {
            title = "AutoBot Deliverable";
        }
        title = truncate(title, 80);

        sections.removeIf(section -> section.heading() == null
                && section.bullets().isEmpty() && Texts.isBlank(section.paragraph()));
        long headingCount = sections.stream().filter(section -> section.heading() != null)
                .count();
        long bulletCount = sections.stream().mapToLong(section -> section.bullets().size()).sum();
        if (sections.isEmpty() || (headingCount == 0 && bulletCount == 0)) {
            RichContentPlanner.Plan plan = RichContentPlanner.plan(title, subtitle, text, format);
            sections = new ArrayList<>();
            for (RichContentPlanner.Section planned : plan.sections()) {
                sections.add(new Section(planned.heading(), planned.bullets(),
                        planned.paragraph()));
            }
            if (!plan.subtitle().isBlank()) {
                subtitle = plan.subtitle();
            }
        }
        if (sections.size() > MAX_SECTIONS) {
            sections = new ArrayList<>(sections.subList(0, MAX_SECTIONS));
        }
        for (Section section : sections) {
            if (!section.bullets().isEmpty()) {
                takeaways.addAll(section.bullets());
            }
        }
        if (takeaways.isEmpty()) {
            takeaways.add("明确目标与验收标准");
            takeaways.add("拆解执行步骤并记录关键决策");
            takeaways.add("在交付前完成人工复核与审批");
        }
        if (takeaways.size() > 6) {
            takeaways = new ArrayList<>(takeaways.subList(0, 6));
        }
        return new DocumentModel(title, truncate(subtitle, 240), List.copyOf(sections),
                List.copyOf(takeaways));
    }

    private void flushSection(List<Section> sections, String heading, List<String> bullets,
            StringBuilder paragraph) {
        if (heading == null && bullets.isEmpty() && paragraph.toString().isBlank()) {
            return;
        }
        List<String> limited = bullets.stream().limit(MAX_BULLETS).toList();
        sections.add(new Section(heading, limited, paragraph.toString().strip()));
    }

    private boolean isDeterministicBoilerplate(String text) {
        if (text == null || text.isBlank()) {
            return true;
        }
        String lower = text.toLowerCase(Locale.ROOT);
        return lower.contains("deterministic agentscope run")
                || lower.contains("deterministic agent run")
                || (lower.contains("deterministic") && lower.contains("## goal")
                        && lower.contains("## answer"))
                || lower.contains("deterministicchatmodel");
    }

    // ------------------------------------------------------------------
    // HTML
    // ------------------------------------------------------------------

    private String renderHtml(DocumentModel model, DeliverableRequest request, String source) {
        if (source != null) {
            String lower = source.toLowerCase(Locale.ROOT);
            if ((lower.contains("<!doctype html") || lower.contains("<html"))
                    && lower.contains("</html>")) {
                return source;
            }
        }
        String generatedAt = TIMESTAMP.format(Instant.now());
        StringBuilder html = new StringBuilder();
        html.append("<!DOCTYPE html>\n<html lang=\"zh-CN\">\n<head>\n<meta charset=\"utf-8\"/>\n")
                .append("<meta name=\"viewport\" content=\"width=device-width, initial-scale=1\"/>\n")
                .append("<title>").append(escapeHtml(model.title())).append("</title>\n")
                .append("<style>")
                .append(":root{--bg:#f5f7fb;--card:#ffffff;--ink:#1f2937;--muted:#6b7280;")
                .append("--accent:#2563eb;--line:#e5e7eb;}*{box-sizing:border-box;}")
                .append("body{margin:0;font-family:ui-sans-serif,system-ui,-apple-system,'Segoe UI',")
                .append("Roboto,'Helvetica Neue',Arial,'PingFang SC','Microsoft YaHei',sans-serif;")
                .append("background:var(--bg);color:var(--ink);line-height:1.65;}")
                .append(".page{max-width:980px;margin:0 auto;padding:40px 24px 64px;}")
                .append("header.hero{background:linear-gradient(135deg,#1e3a8a,#2563eb);color:#fff;")
                .append("border-radius:18px;padding:36px 40px;box-shadow:0 16px 40px rgba(37,99,235,.25);}")
                .append("header.hero h1{margin:0 0 12px;font-size:32px;line-height:1.25;}")
                .append("header.hero p{margin:0;opacity:.9;font-size:15px;}")
                .append(".meta{margin-top:18px;display:flex;flex-wrap:wrap;gap:8px;font-size:13px;opacity:.85;}")
                .append(".chip{background:rgba(255,255,255,.16);padding:4px 10px;border-radius:999px;}")
                .append(".grid{display:grid;grid-template-columns:repeat(auto-fit,minmax(280px,1fr));")
                .append("gap:18px;margin-top:24px;}")
                .append("section.card{background:var(--card);border:1px solid var(--line);border-radius:16px;")
                .append("padding:22px 24px;box-shadow:0 6px 18px rgba(15,23,42,.05);}")
                .append("section.card h2{margin:0 0 10px;font-size:18px;color:#111827;}")
                .append("section.card p{margin:0 0 10px;color:#374151;white-space:pre-wrap;}")
                .append("ul{margin:8px 0 0;padding-left:20px;}li{margin:6px 0;color:#374151;}")
                .append(".takeaways{margin-top:24px;background:#eff6ff;border:1px solid #bfdbfe;")
                .append("border-radius:16px;padding:20px 24px;}")
                .append(".takeaways h2{margin:0 0 10px;font-size:17px;color:#1e40af;}")
                .append("footer{margin-top:32px;color:var(--muted);font-size:12px;text-align:center;}")
                .append("@media print{body{background:#fff}.page{padding:0}header.hero{box-shadow:none}")
                .append("section.card{break-inside:avoid;box-shadow:none}}")
                .append("</style>\n</head>\n<body>\n<div class=\"page\">\n<header class=\"hero\">\n")
                .append("<h1>").append(escapeHtml(model.title())).append("</h1>\n");
        if (!model.subtitle().isBlank()) {
            html.append("<p>").append(escapeHtml(model.subtitle())).append("</p>\n");
        }
        html.append("<div class=\"meta\"><span class=\"chip\">AutoBot 交付物</span>")
                .append("<span class=\"chip\">格式：HTML</span>")
                .append("<span class=\"chip\">生成时间：").append(generatedAt).append("</span>")
                .append("<span class=\"chip\">").append(model.sections().size())
                .append(" 个章节</span></div>\n</header>\n<div class=\"grid\">\n");
        for (Section section : model.sections()) {
            html.append("<section class=\"card\">\n<h2>")
                    .append(escapeHtml(section.heading() == null ? "内容" : section.heading()))
                    .append("</h2>\n");
            if (!section.paragraph().isBlank()) {
                html.append("<p>").append(escapeHtml(section.paragraph())).append("</p>\n");
            }
            if (!section.bullets().isEmpty()) {
                html.append("<ul>\n");
                for (String bullet : section.bullets()) {
                    html.append("<li>").append(escapeHtml(bullet)).append("</li>\n");
                }
                html.append("</ul>\n");
            }
            html.append("</section>\n");
        }
        html.append("</div>\n<div class=\"takeaways\">\n<h2>关键要点</h2>\n<ul>\n");
        for (String takeaway : model.takeaways()) {
            html.append("<li>").append(escapeHtml(takeaway)).append("</li>\n");
        }
        html.append("</ul>\n</div>\n<footer>Generated by AutoBot · ").append(generatedAt)
                .append("</footer>\n</div>\n</body>\n</html>\n");
        return html.toString();
    }

    // ------------------------------------------------------------------
    // Markdown
    // ------------------------------------------------------------------

    private String renderMarkdown(DocumentModel model, DeliverableRequest request) {
        StringBuilder markdown = new StringBuilder();
        markdown.append("# ").append(model.title()).append("\n\n");
        if (!model.subtitle().isBlank()) {
            markdown.append("> ").append(model.subtitle()).append("\n\n");
        }
        markdown.append(FENCE).append("\nformat: markdown | generated: ")
                .append(TIMESTAMP.format(Instant.now())).append(" | sections: ")
                .append(model.sections().size()).append("\n").append(FENCE).append("\n\n");
        for (Section section : model.sections()) {
            markdown.append("## ")
                    .append(section.heading() == null ? "内容" : section.heading()).append("\n\n");
            if (!section.paragraph().isBlank()) {
                markdown.append(section.paragraph()).append("\n\n");
            }
            for (String bullet : section.bullets()) {
                markdown.append("- ").append(bullet).append('\n');
            }
            if (!section.bullets().isEmpty()) {
                markdown.append('\n');
            }
        }
        markdown.append("## 关键要点\n\n");
        for (String takeaway : model.takeaways()) {
            markdown.append("- ").append(takeaway).append('\n');
        }
        markdown.append("\n---\n\n*Generated by AutoBot*\n");
        return markdown.toString();
    }

    // ------------------------------------------------------------------
    // Mind map (XMind-inspired JSON)
    // ------------------------------------------------------------------

    private String renderMindmap(DocumentModel model, DeliverableRequest request, String source) {
        if (source != null && isMindMapJson(source)) {
            try {
                return MindMapCodec.toJson(MindMapCodec.parse(source, model.title()));
            } catch (RuntimeException ignored) {
                // Invalid model output falls back to the deterministic outline below.
            }
        }
        String markdown = source;
        if (Texts.isBlank(markdown) || isDeterministicBoilerplate(markdown)
                || !hasMindMapOutline(markdown)) {
            markdown = markdownFromModel(model);
        }
        MindMapCodec.Document document = MindMapCodec.fromMarkdown(markdown, model.title());
        return MindMapCodec.toJson(document);
    }

    private boolean hasMindMapOutline(String source) {
        if (source == null) {
            return false;
        }
        for (String line : source.split("\\R")) {
            String value = line.strip();
            if (value.matches("^#{1,6}\\s+.*") || value.matches("^[-*+]\\s+.*")) {
                return true;
            }
        }
        return false;
    }

    private String markdownFromModel(DocumentModel model) {
        StringBuilder markdown = new StringBuilder("# ").append(model.title()).append("\n");
        if (!model.subtitle().isBlank()) {
            markdown.append("\n> ").append(model.subtitle()).append('\n');
        }
        for (Section section : model.sections()) {
            markdown.append("\n## ").append(section.heading() == null ? "内容" : section.heading())
                    .append('\n');
            if (!section.paragraph().isBlank()) {
                markdown.append("> ").append(truncate(section.paragraph(), 300)).append('\n');
            }
            for (String bullet : section.bullets()) {
                markdown.append("- ").append(bullet).append('\n');
            }
        }
        return markdown.toString();
    }

    private boolean isMindMapJson(String source) {
        if (source == null || source.isBlank()) {
            return false;
        }
        try {
            var json = com.example.grokbot.common.util.JsonUtils.read(source.strip());
            if (json.isArray()) {
                for (var item : json) {
                    if (item.isObject() && item.has("rootTopic")) {
                        return true;
                    }
                }
                return false;
            }
            return json.isObject() && (json.has("rootTopic")
                    || (json.path("root").isObject()
                            && (!json.path("type").asText("").isBlank()
                                    ? "mindmap".equals(json.path("type").asText())
                                    : true)));
        } catch (RuntimeException ignored) {
            return false;
        }
    }

    // ------------------------------------------------------------------
    // System architecture diagram
    // ------------------------------------------------------------------

    private String renderArchitecture(DocumentModel model, DeliverableRequest request,
            String source) {
        if (source != null && isArchitectureJson(source)) {
            try {
                return ArchitectureDocument.parse(source, model.title()).toJson();
            } catch (RuntimeException ignored) {
                // Invalid model output falls back to the deterministic reference architecture.
            }
        }
        List<String> services = new ArrayList<>();
        for (Section section : model.sections()) {
            if (section.heading() != null && !section.heading().isBlank()
                    && !section.heading().contains("关键要点")
                    && services.size() < 4) {
                services.add(section.heading());
            }
        }
        ArchitectureDocument document = ArchitectureDocument.defaultFor(model.title(),
                model.subtitle().isBlank() ? request.prompt() : model.subtitle(),
                request.prompt(), services);
        return document.toJson();
    }

    private boolean isArchitectureJson(String source) {
        if (source == null || source.isBlank()) {
            return false;
        }
        try {
            var json = com.example.grokbot.common.util.JsonUtils.read(source.strip());
            return json.isObject() && json.path("nodes").isArray()
                    && (!json.path("type").asText("").isBlank()
                            ? "architecture".equals(json.path("type").asText())
                            : true);
        } catch (RuntimeException ignored) {
            return false;
        }
    }

    // ------------------------------------------------------------------
    // draw.io
    // ------------------------------------------------------------------

    private String renderDrawio(DocumentModel model, DeliverableRequest request, String source) {
        if (source != null && source.contains("<mxfile") && source.contains("</mxfile>")
                && source.contains("<mxGraphModel")) {
            return source;
        }
        String generatedAt = TIMESTAMP.format(Instant.now());
        List<Section> sections = model.sections();
        int columns = Math.min(3, Math.max(1, sections.size()));
        int[] xs = {60, 360, 660};
        StringBuilder xml = new StringBuilder();
        xml.append("<mxfile host=\"app.diagrams.net\" agent=\"grokbot\" version=\"24.7.17\" type=\"device\">\n")
                .append("  <diagram id=\"grokbot-").append(slugId(model.title()))
                .append("\" name=\"Deliverable\">\n")
                .append("    <mxGraphModel dx=\"1400\" dy=\"900\" grid=\"1\" gridSize=\"10\" guides=\"1\" ")
                .append("tooltips=\"1\" connect=\"1\" arrows=\"1\" fold=\"1\" page=\"1\" pageScale=\"1\" ")
                .append("pageWidth=\"1400\" pageHeight=\"900\" math=\"0\" shadow=\"0\">\n")
                .append("      <root>\n")
                .append("        <mxCell id=\"0\"/>\n")
                .append("        <mxCell id=\"1\" parent=\"0\"/>\n")
                .append("        <mxCell id=\"title\" value=\"").append(escapeXml(model.title()))
                .append("\" style=\"rounded=1;whiteSpace=wrap;html=1;fillColor=#1e3a8a;")
                .append("fontColor=#ffffff;fontSize=18;fontStyle=1;strokeColor=none;\" vertex=\"1\" parent=\"1\">\n")
                .append("          <mxGeometry x=\"380\" y=\"40\" width=\"500\" height=\"60\" as=\"geometry\"/>\n")
                .append("        </mxCell>\n");
        int index = 0;
        for (Section section : sections) {
            int row = index / columns;
            int column = index % columns;
            int x = xs[column];
            int y = 160 + row * 170;
            String cellId = "section-" + index;
            String heading = section.heading() == null ? "内容" : section.heading();
            StringBuilder value = new StringBuilder("<b>").append(escapeHtml(heading)).append("</b>");
            for (String bullet : section.bullets().stream().limit(3).toList()) {
                value.append("<br/>• ").append(escapeHtml(truncate(bullet, 80)));
            }
            xml.append("        <mxCell id=\"").append(cellId).append("\" value=\"")
                    .append(escapeXml(value.toString()))
                    .append("\" style=\"rounded=1;whiteSpace=wrap;html=1;fillColor=#dae8fc;")
                    .append("strokeColor=#6c8ebf;fontSize=13;align=left;spacing=8;\" vertex=\"1\" parent=\"1\">\n")
                    .append("          <mxGeometry x=\"").append(x).append("\" y=\"").append(y)
                    .append("\" width=\"").append(columns == 1 ? 300 : 260)
                    .append("\" height=\"120\" as=\"geometry\"/>\n")
                    .append("        </mxCell>\n");
            xml.append("        <mxCell id=\"edge-").append(index)
                    .append("\" style=\"edgeStyle=orthogonalEdgeStyle;rounded=0;html=1;endArrow=block;")
                    .append("strokeColor=#6c8ebf;\" edge=\"1\" parent=\"1\" source=\"title\" target=\"")
                    .append(cellId).append("\">\n")
                    .append("          <mxGeometry relative=\"1\" as=\"geometry\"/>\n")
                    .append("        </mxCell>\n");
            index++;
            if (index >= MAX_SECTIONS) {
                break;
            }
        }
        xml.append("        <mxCell id=\"footer\" value=\"Generated by AutoBot · ")
                .append(escapeXml(generatedAt))
                .append("\" style=\"text;html=1;strokeColor=none;fillColor=none;fontColor=#6b7280;")
                .append("fontSize=11;align=left;\" vertex=\"1\" parent=\"1\">\n")
                .append("          <mxGeometry x=\"60\" y=\"").append(160 + ((sections.size() / columns) + 1) * 170)
                .append("\" width=\"600\" height=\"30\" as=\"geometry\"/>\n")
                .append("        </mxCell>\n")
                .append("      </root>\n")
                .append("    </mxGraphModel>\n")
                .append("  </diagram>\n")
                .append("</mxfile>\n");
        return xml.toString();
    }

    // ------------------------------------------------------------------
    // Excalidraw
    // ------------------------------------------------------------------

    private String renderExcalidraw(DocumentModel model, DeliverableRequest request, String source) {
        if (source != null && isExcalidrawJson(source)) {
            return source;
        }
        ObjectNode root = JSON.createObjectNode();
        root.put("type", "excalidraw");
        root.put("version", 2);
        root.put("source", "grokbot");
        root.put("generator", "grokbot-template");
        ArrayNode elements = root.putArray("elements");
        long seed = Math.abs(model.title().hashCode()) + 500L;
        List<Section> sections = model.sections().stream().limit(MAX_SECTIONS).toList();
        int columns = 4;
        int rows = Math.max(1, (int) Math.ceil(sections.size() / (double) columns));
        int cardW = 280;
        int cardH = 150;
        int cardX = 58;
        int cardY = 310;
        int gapX = 30;
        int gapY = 30;
        int canvasW = 1320;
        int actionY = Math.max(cardY + rows * (cardH + gapY) + 24, 660);
        int canvasH = actionY + 150;

        excalidrawRect(elements, "whiteboard", 32, 32, canvasW - 64, canvasH - 64,
                "#fbfcff", "#cbd5e1", seed++, true, 3);
        excalidrawText(elements, "board-label", 58, 52, 400, 20, "AUTOBOT · WORKSHOP MAP",
                10, "#64748b", "left", seed++);
        excalidrawText(elements, "title", 58, 78, 880, 42, model.title(), 30, "#0f172a",
                "left", seed++);
        if (!model.subtitle().isBlank()) {
            excalidrawText(elements, "subtitle", 58, 126, 900, 24,
                    truncate(model.subtitle(), 100), 14, "#64748b", "left", seed++);
        }
        excalidrawRect(elements, "badge", canvasW - 282, 78, 200, 30, "#eef2ff", "#c7d2fe",
                seed++, false, 3);
        excalidrawText(elements, "badge-text", canvasW - 272, 85, 180, 18,
                "EXCALIDRAW · EDITABLE", 10, "#4338ca", "center", seed++);

        excalidrawMetric(elements, "metric-1", 58, 176, "交付形态", "可编辑白板",
                "原生 Excalidraw JSON", "#eef2ff", "#4f46e5", seed);
        excalidrawMetric(elements, "metric-2", 398, 176, "内容模块", sections.size() + " 个",
                "结构化拆解与行动项", "#ecfdf5", "#0f766e", seed + 10);
        excalidrawMetric(elements, "metric-3", 738, 176, "使用方式", "评审 → 行动",
                "拖拽编辑 · 导出 PNG/SVG", "#fff7ed", "#c2410c", seed + 20);

        String[] fills = {"#ffffff", "#f8fafc", "#eff6ff", "#f0fdfa", "#fff7ed", "#fdf2f8", "#f5f3ff"};
        String[] strokes = {"#4f46e5", "#0f766e", "#2563eb", "#0f766e", "#c2410c", "#be185d", "#6d28d9"};
        int index = 0;
        for (Section section : sections) {
            int column = index % columns;
            int row = index / columns;
            int x = cardX + column * (cardW + gapX);
            int y = cardY + row * (cardH + gapY);
            String id = "section-" + index;
            String stroke = strokes[index % strokes.length];
            excalidrawRect(elements, id, x, y, cardW, cardH, fills[index % fills.length],
                    stroke, seed + 100 + index, false, 3);
            excalidrawRect(elements, id + "-no", x + 18, y + 18, 36, 22, stroke, stroke,
                    seed + 200 + index, false, 3);
            excalidrawText(elements, id + "-no-text", x + 18, y + 21, 36, 16,
                    String.format("%02d", index + 1), 10, "#ffffff", "center", seed + 300 + index);
            excalidrawText(elements, id + "-title", x + 66, y + 20, cardW - 86, 24,
                    truncate(section.heading() == null ? "内容" : section.heading(), 22),
                    16, stroke, "left", seed + 400 + index);
            int bulletY = y + 56;
            int bulletCount = 0;
            for (String bullet : section.bullets()) {
                if (bulletCount >= 3) {
                    break;
                }
                excalidrawText(elements, id + "-b" + bulletCount, x + 20, bulletY,
                        cardW - 40, 18, "• " + truncate(bullet, 34), 12, "#334155",
                        "left", seed + 500 + index * 10 + bulletCount);
                bulletY += 24;
                bulletCount++;
            }
            index++;
        }

        excalidrawText(elements, "actions-label", 58, actionY, 300, 20,
                "NEXT ACTIONS", 10, "#64748b", "left", seed + 800);
        String[] actions = {"① 确认范围与目标", "② 对齐指标与边界", "③ 评审并排期"};
        for (int i = 0; i < actions.length; i++) {
            int x = 58 + i * 400;
            excalidrawRect(elements, "action-" + i, x, actionY + 26, 360, 46, "#0f172a",
                    "#0f172a", seed + 900 + i, false, 3);
            excalidrawText(elements, "action-text-" + i, x + 18, actionY + 40, 324, 18,
                    actions[i], 12, "#ffffff", "left", seed + 950 + i);
        }
        excalidrawText(elements, "legend", 58, canvasH - 70, 900, 18,
                "颜色 = 主题模块 · 每张卡片可直接拖拽编辑 · 适合评审、工作坊与汇报",
                10, "#94a3b8", "left", seed + 1100);
        ObjectNode appState = root.putObject("appState");
        appState.put("gridSize", 20);
        appState.put("viewBackgroundColor", "#ffffff");
        root.putObject("files");
        try {
            return JSON.writerWithDefaultPrettyPrinter().writeValueAsString(root);
        } catch (Exception error) {
            throw new IllegalStateException("Unable to render Excalidraw JSON", error);
        }
    }

    private void excalidrawMetric(ArrayNode elements, String id, int x, int y, String label,
            String value, String caption, String fill, String stroke, long seed) {
        excalidrawRect(elements, id, x, y, 300, 100, fill, stroke, seed, false, 3);
        excalidrawText(elements, id + "-label", x + 18, y + 14, 260, 16, label, 10,
                "#64748b", "left", seed + 1);
        excalidrawText(elements, id + "-value", x + 18, y + 34, 260, 30, value, 22,
                stroke, "left", seed + 2);
        excalidrawText(elements, id + "-caption", x + 18, y + 72, 260, 16, caption, 9,
                "#94a3b8", "left", seed + 3);
    }

    private void excalidrawRect(ArrayNode elements, String id, int x, int y, int width,
            int height, String fill, String stroke, long seed, boolean dashed, int roundness) {
        ObjectNode element = elements.addObject();
        element.put("id", id);
        element.put("type", "rectangle");
        element.put("x", x);
        element.put("y", y);
        element.put("width", width);
        element.put("height", height);
        element.put("angle", 0);
        element.put("strokeColor", stroke);
        element.put("backgroundColor", fill);
        element.put("fillStyle", "solid");
        element.put("strokeWidth", 1.5);
        element.put("strokeStyle", dashed ? "dashed" : "solid");
        element.put("roughness", 1);
        element.put("opacity", 100);
        element.putArray("groupIds");
        element.putNull("frameId");
        if (roundness > 0) {
            element.putObject("roundness").put("type", roundness);
        } else {
            element.putNull("roundness");
        }
        element.put("seed", seed);
        element.put("version", 1);
        element.put("versionNonce", seed + 7);
        element.put("isDeleted", false);
        element.putArray("boundElements");
        element.put("updated", 1L);
        element.putNull("link");
        element.put("locked", false);
    }

    private void excalidrawEllipse(ArrayNode elements, String id, int x, int y, int width,
            int height, String fill, String stroke, long seed) {
        ObjectNode element = elements.addObject();
        element.put("id", id);
        element.put("type", "ellipse");
        element.put("x", x);
        element.put("y", y);
        element.put("width", width);
        element.put("height", height);
        element.put("angle", 0);
        element.put("strokeColor", stroke);
        element.put("backgroundColor", fill);
        element.put("fillStyle", "solid");
        element.put("strokeWidth", 1.5);
        element.put("strokeStyle", "solid");
        element.put("roughness", 1);
        element.put("opacity", 100);
        element.putArray("groupIds");
        element.putNull("frameId");
        element.putNull("roundness");
        element.put("seed", seed);
        element.put("version", 1);
        element.put("versionNonce", seed + 5);
        element.put("isDeleted", false);
        element.putArray("boundElements");
        element.put("updated", 1L);
        element.putNull("link");
        element.put("locked", false);
    }

    private void excalidrawText(ArrayNode elements, String id, int x, int y, int width,
            int height, String text, int size, String color, String align, long seed) {
        ObjectNode element = elements.addObject();
        element.put("id", id);
        element.put("type", "text");
        element.put("x", x);
        element.put("y", y);
        element.put("width", width);
        element.put("height", height);
        element.put("angle", 0);
        element.put("strokeColor", color);
        element.put("backgroundColor", "transparent");
        element.put("fillStyle", "solid");
        element.put("strokeWidth", 1);
        element.put("strokeStyle", "solid");
        element.put("roughness", 1);
        element.put("opacity", 100);
        element.putArray("groupIds");
        element.putNull("frameId");
        element.putNull("roundness");
        element.put("seed", seed);
        element.put("version", 1);
        element.put("versionNonce", seed + 3);
        element.put("isDeleted", false);
        element.putArray("boundElements");
        element.put("updated", 1L);
        element.putNull("link");
        element.put("locked", false);
        element.put("text", text);
        element.put("fontSize", size);
        element.put("fontFamily", 2);
        element.put("textAlign", align);
        element.put("verticalAlign", "top");
        element.putNull("containerId");
        element.put("originalText", text);
        element.put("lineHeight", 1.25);
        element.put("baseline", size);
    }

    // ------------------------------------------------------------------
    // Helpers
    // ------------------------------------------------------------------

    /** Removes a Markdown code fence wrapping the model output (LLMs often return fenced code). */
    private String unwrapCodeFence(String source) {
        String text = source == null ? "" : source.strip();
        if (text.startsWith(FENCE) || text.startsWith("~~~")) {
            int newline = text.indexOf('\n');
            if (newline > 0) {
                text = text.substring(newline + 1).strip();
            }
        }
        if (text.endsWith(FENCE)) {
            text = text.substring(0, text.length() - FENCE.length()).strip();
        } else if (text.endsWith("~~~")) {
            text = text.substring(0, text.length() - 3).strip();
        }
        return text;
    }

    /** Validates that the model returned a usable Excalidraw document before preserving it. */
    private boolean isExcalidrawJson(String source) {
        try {
            var json = com.example.grokbot.common.util.JsonUtils.read(source);
            return "excalidraw".equals(json.path("type").asText())
                    && json.path("elements").isArray()
                    && json.path("elements").size() > 0;
        } catch (RuntimeException ignored) {
            return false;
        }
    }

    /** Extracts a human title from model-authored HTML / draw.io / Excalidraw documents. */
    private String extractFormatTitle(String text, DeliverableFormat format) {
        if (text == null || text.isBlank() || format == null) {
            return null;
        }
        return switch (format) {
            case HTML -> match(text, "(?is)<title[^>]*>(.*?)</title>");
            case DRAWIO -> {
                String name = match(text, "(?is)<diagram[^>]*\\bname=\"([^\"]+)\"");
                yield name == null ? stripHtml(match(text, "(?is)value=\"([^\"]+)\"")) : name;
            }
            case EXCALIDRAW -> excalidrawTitle(text);
            case MERMAID -> {
                String diagramTitle = match(text, "(?im)^\\s*title:\\s*(.+)$");
                if (diagramTitle != null) {
                    yield diagramTitle;
                }
                yield stripHtml(match(text, "(?s)\\[([^\\]]+)]"));
            }
            case OPEN_DESIGN -> openDesignTitle(text);
            case SVG -> {
                String svgTitle = match(text, "(?is)<title[^>]*>(.*?)</title>");
                if (svgTitle == null) {
                    svgTitle = match(text, "(?is)<text[^>]*>(.*?)</text>");
                }
                yield svgTitle;
            }
            case PPTX -> match(text, "(?m)^#\\s+(.+)$");
            case MINDMAP -> {
                try {
                    yield MindMapCodec.parse(text, null).title();
                } catch (RuntimeException ignored) {
                    yield null;
                }
            }
            case ARCHITECTURE -> {
                try {
                    yield ArchitectureDocument.parse(text, null).title();
                } catch (RuntimeException ignored) {
                    yield null;
                }
            }
            case MARKDOWN -> null;
        };
    }

    private String excalidrawTitle(String text) {
        try {
            var json = com.example.grokbot.common.util.JsonUtils.read(text);
            for (var element : json.path("elements")) {
                if ("text".equals(element.path("type").asText())) {
                    String value = element.path("text").asText("");
                    if (!value.isBlank()) {
                        return value.lines().findFirst().orElse(value).strip();
                    }
                }
            }
        } catch (RuntimeException ignored) {
            return null;
        }
        return null;
    }

    private String match(String text, String regex) {
        var matcher = java.util.regex.Pattern.compile(regex).matcher(text);
        if (matcher.find()) {
            String value = matcher.group(1).strip();
            if (!value.isBlank()) {
                return unescapeXml(value);
            }
        }
        return null;
    }

    private String stripHtml(String value) {
        return value == null ? null : value.replaceAll("<[^>]+>", " ").replaceAll("\\s+", " ").strip();
    }

    private String unescapeXml(String value) {
        return value.replace("&amp;", "&").replace("&lt;", "<").replace("&gt;", ">")
                .replace("&quot;", "\"").replace("&#39;", "'");
    }

    private String renderMermaid(DocumentModel model, DeliverableRequest request, String source) {
        if (isMermaidSource(source)) {
            return source.strip();
        }
        String title = model.title() == null || model.title().isBlank()
                ? (request.title() == null ? "AutoBot Mermaid" : request.title())
                : model.title();
        String rootId = "root";
        StringBuilder sb = new StringBuilder("flowchart TD\n");
        sb.append("  ").append(rootId).append("[\"").append(mermaidLabel(title)).append("\"]\n");
        int index = 0;
        for (Section section : model.sections()) {
            String heading = section.heading() == null ? "要点" : section.heading();
            String sectionId = "s" + (index++);
            sb.append("  ").append(rootId).append(" --> ").append(sectionId)
                    .append("[\"").append(mermaidLabel(heading)).append("\"]\n");
            int bullet = 0;
            for (String item : section.bullets()) {
                String itemId = sectionId + "_" + (bullet++);
                sb.append("  ").append(sectionId).append(" --> ").append(itemId)
                        .append("[\"").append(mermaidLabel(item)).append("\"]\n");
            }
        }
        if (index == 0) {
            sb.append("  root --> a[\"开始\"]\n");
        }
        return sb.toString();
    }

    private String renderOpenDesign(DocumentModel model, DeliverableRequest request, String source) {
        if (isOpenDesignJson(source)) {
            return source.strip();
        }
        String title = model.title() == null || model.title().isBlank()
                ? (request.title() == null ? "Open Design" : request.title())
                : model.title();
        String subtitle = model.subtitle().isBlank()
                ? (request.prompt() == null ? "AutoBot 设计稿" : request.prompt())
                : model.subtitle();
        java.util.List<Map<String, Object>> elements = new java.util.ArrayList<>();
        elements.add(element("rect", 0, 0, 1200, 860, Map.of("fill", "#f8fafc")));
        elements.add(element("rect", 0, 0, 1200, 72, Map.of("fill", "#ffffff", "stroke", "#e2e8f0")));
        elements.add(element("rect", 40, 20, 36, 36, Map.of("fill", "#2563eb", "radius", 10)));
        elements.add(element("text", 86, 27, 220, 24, Map.of("text", "AutoBot", "fontSize", 18,
                "weight", 700, "color", "#0f172a")));
        elements.add(element("text", 330, 30, 120, 20, Map.of("text", "产品", "fontSize", 13,
                "color", "#475569")));
        elements.add(element("text", 430, 30, 120, 20, Map.of("text", "方案", "fontSize", 13,
                "color", "#475569")));
        elements.add(element("text", 530, 30, 120, 20, Map.of("text", "定价", "fontSize", 13,
                "color", "#475569")));
        elements.add(element("button", 960, 20, 96, 34, Map.of("text", "预约演示", "fill", "#2563eb")));
        elements.add(element("badge", 1070, 24, 90, 24, Map.of("text", "BETA", "fill", "#ecfdf5",
                "color", "#047857")));

        elements.add(element("rect", 40, 100, 1120, 250, Map.of("fill", "#0f172a", "radius", 22)));
        elements.add(element("circle", 900, 80, 260, 260, Map.of("fill", "#1e3a8a", "opacity", 80)));
        elements.add(element("circle", 1020, 180, 120, 120, Map.of("fill", "#7c3aed", "opacity", 70)));
        elements.add(element("badge", 78, 130, 160, 28, Map.of("text", "AI 原生 · 可编辑",
                "fill", "#1e293b", "color", "#93c5fd")));
        elements.add(element("text", 78, 172, 760, 54, Map.of("text", truncate(title, 32),
                "fontSize", 34, "weight", 700, "color", "#ffffff")));
        elements.add(element("text", 78, 238, 740, 50, Map.of("text", truncate(subtitle, 46),
                "fontSize", 14, "color", "#cbd5e1")));
        elements.add(element("button", 78, 300, 150, 42, Map.of("text", "开始使用", "fill", "#3b82f6")));
        elements.add(element("button", 244, 300, 150, 42, Map.of("text", "查看架构", "fill", "#1e293b")));
        elements.add(element("text", 900, 300, 220, 20, Map.of("text", "AUTOBOT DESIGN SYSTEM",
                "fontSize", 9, "color", "#64748b")));

        String[] metrics = {"交付速度", "自动化", "可编辑"};
        String[] values = {"分钟级", "AI + 人工", "原生 JSON"};
        for (int i = 0; i < 3; i++) {
            int x = 40 + i * 380;
            elements.add(element("rect", x, 376, 360, 92, Map.of("fill", "#ffffff",
                    "stroke", "#e2e8f0", "radius", 16)));
            elements.add(element("text", x + 22, 392, 200, 18, Map.of("text", metrics[i],
                    "fontSize", 11, "color", "#64748b")));
            elements.add(element("text", x + 22, 414, 300, 28, Map.of("text", values[i],
                    "fontSize", 22, "weight", 700, "color", "#0f172a")));
            elements.add(element("circle", x + 310, 398, 26, 26, Map.of("fill", i == 0 ? "#dbeafe" :
                    i == 1 ? "#ecfdf5" : "#fef3c7")));
        }

        List<Section> sections = model.sections().stream().limit(6).toList();
        for (int i = 0; i < Math.min(3, sections.size()); i++) {
            Section section = sections.get(i);
            int x = 40 + i * 380;
            elements.add(element("rect", x, 496, 360, 210, Map.of("fill", "#ffffff",
                    "stroke", "#e2e8f0", "radius", 18)));
            elements.add(element("badge", x + 22, 516, 64, 24, Map.of("text",
                    String.format("%02d", i + 1), "fill", i == 0 ? "#eff6ff" :
                            i == 1 ? "#ecfdf5" : "#fff7ed", "color", i == 0 ? "#1d4ed8" :
                            i == 1 ? "#047857" : "#c2410c")));
            elements.add(element("text", x + 96, 516, 240, 26, Map.of("text",
                    truncate(section.heading() == null ? "模块" : section.heading(), 18),
                    "fontSize", 17, "weight", 700, "color", "#0f172a")));
            int lineY = 556;
            for (String bullet : section.bullets()) {
                elements.add(element("text", x + 22, lineY, 316, 18, Map.of("text",
                        "• " + truncate(bullet, 34), "fontSize", 11, "color", "#475569")));
                lineY += 22;
                if (lineY > 688) {
                    break;
                }
            }
        }

        elements.add(element("rect", 40, 728, 1120, 96, Map.of("fill", "#ffffff",
                "stroke", "#e2e8f0", "radius", 18)));
        elements.add(element("text", 64, 746, 340, 22, Map.of("text", "下一步行动",
                "fontSize", 13, "weight", 700, "color", "#0f172a")));
        List<String> actions = new java.util.ArrayList<>();
        for (Section section : sections) {
            if (actions.size() >= 4) {
                break;
            }
            if (!section.bullets().isEmpty()) {
                actions.add(truncate(section.bullets().get(0), 40));
            }
        }
        if (actions.isEmpty()) {
            actions.add("确认目标与范围");
            actions.add("对齐关键指标");
            actions.add("安排评审与排期");
        }
        int actionX = 64;
        for (int i = 0; i < actions.size() && i < 4; i++) {
            elements.add(element("badge", actionX, 778, 260, 26, Map.of("text",
                    (i + 1) + "  " + actions.get(i), "fill", "#f8fafc", "color", "#475569")));
            actionX += 272;
        }
        elements.add(element("text", 40, 834, 800, 16, Map.of("text",
                "AutoBot · Open Design · 可导出 JSON 继续编辑", "fontSize", 9, "color", "#94a3b8")));

        Map<String, Object> root = new LinkedHashMap<>();
        root.put("type", "open-design");
        root.put("version", "1.0");
        root.put("title", title);
        root.put("canvas", Map.of("width", 1200, "height", 860, "background", "#f8fafc"));
        root.put("theme", Map.of("primary", "#2563eb", "text", "#0f172a", "muted", "#64748b",
                "surface", "#ffffff", "border", "#e2e8f0"));
        root.put("elements", elements);
        try {
            return JSON.writeValueAsString(root);
        } catch (Exception error) {
            return "{\"type\":\"open-design\",\"version\":\"1.0\",\"title\":\"" + title
                    + "\",\"elements\":[]}";
        }
    }

    private Map<String, Object> element(String type, int x, int y, int w, int h,
            Map<String, Object> extra) {
        Map<String, Object> element = new LinkedHashMap<>();
        element.put("type", type);
        element.put("x", x);
        element.put("y", y);
        element.put("w", w);
        element.put("h", h);
        element.putAll(extra);
        return element;
    }

    private String mermaidLabel(String value) {
        return value == null ? "" : value.replace("\"", "'").replace("\n", " ").strip();
    }

    private boolean isMermaidSource(String source) {
        if (source == null || source.isBlank()) {
            return false;
        }
        String text = source.strip().replaceFirst("(?s)^---\\s*\\n.*?\\n---\\s*\\n", "").strip();
        String first = text.lines()
                .map(String::strip)
                .filter(line -> !line.isBlank() && !line.startsWith("%%"))
                .findFirst().orElse("");
        String lower = first.toLowerCase(Locale.ROOT);
        return lower.startsWith("flowchart") || lower.startsWith("graph ")
                || lower.startsWith("sequencediagram") || lower.startsWith("classdiagram")
                || lower.startsWith("statediagram") || lower.startsWith("erdiagram")
                || lower.startsWith("gantt") || lower.startsWith("pie")
                || lower.startsWith("journey") || lower.startsWith("mindmap")
                || lower.startsWith("timeline") || lower.startsWith("quadrantchart")
                || lower.startsWith("xychart") || lower.startsWith("block-beta")
                || lower.startsWith("sankey-beta") || lower.startsWith("gitgraph")
                || lower.startsWith("c4");
    }

    private boolean isOpenDesignJson(String source) {
        if (source == null || source.isBlank()) {
            return false;
        }
        try {
            var json = com.example.grokbot.common.util.JsonUtils.read(source);
            return json.path("elements").isArray()
                    && (json.path("type").asText("").contains("design")
                    || json.path("canvas").isObject());
        } catch (RuntimeException ignored) {
            return false;
        }
    }

    private String openDesignTitle(String text) {
        try {
            var json = com.example.grokbot.common.util.JsonUtils.read(text);
            String title = json.path("title").asText("");
            return title.isBlank() ? null : title;
        } catch (RuntimeException ignored) {
            return null;
        }
    }

    private String renderSvg(DocumentModel model, DeliverableRequest request, String source) {
        if (isSvgSource(source)) {
            return source.strip();
        }
        String title = model.title() == null || model.title().isBlank()
                ? (request.title() == null ? "AutoBot SVG" : request.title())
                : model.title();
        String subtitle = model.subtitle().isBlank()
                ? (request.prompt() == null ? "AutoBot 信息图" : request.prompt())
                : model.subtitle();
        int width = 1200;
        int height = 960;
        int cardW = 360;
        int cardH = 190;
        int cardX1 = 40;
        int cardX2 = 420;
        int cardY = 440;
        List<Section> sections = model.sections();
        StringBuilder svg = new StringBuilder();
        svg.append("<svg xmlns=\"http://www.w3.org/2000/svg\" width=\"").append(width)
                .append("\" height=\"").append(height).append("\" viewBox=\"0 0 ")
                .append(width).append(' ').append(height).append("\">");
        svg.append("<defs><linearGradient id=\"hero\" x1=\"0\" y1=\"0\" x2=\"1\" y2=\"1\">")
                .append("<stop offset=\"0%\" stop-color=\"#0f172a\"/>")
                .append("<stop offset=\"100%\" stop-color=\"#1e3a8a\"/></linearGradient>")
                .append("<linearGradient id=\"accent\" x1=\"0\" y1=\"0\" x2=\"1\" y2=\"0\">")
                .append("<stop offset=\"0%\" stop-color=\"#3b82f6\"/>")
                .append("<stop offset=\"100%\" stop-color=\"#7c3aed\"/></linearGradient></defs>");
        svg.append("<title>").append(escapeXml(title)).append("</title>");
        svg.append("<rect width=\"").append(width).append("\" height=\"").append(height)
                .append("\" fill=\"#f8fafc\"/>");
        svg.append("<rect x=\"40\" y=\"32\" width=\"1120\" height=\"270\" rx=\"24\" fill=\"url(#hero)\"/>");
        svg.append("<circle cx=\"1020\" cy=\"100\" r=\"130\" fill=\"#1e40af\" opacity=\"0.55\"/>");
        svg.append("<circle cx=\"1120\" cy=\"240\" r=\"80\" fill=\"#7c3aed\" opacity=\"0.45\"/>");
        svg.append("<rect x=\"76\" y=\"66\" width=\"150\" height=\"28\" rx=\"14\" fill=\"#1e293b\"/>");
        svg.append("<text x=\"96\" y=\"85\" font-family=\"Arial, PingFang SC, Microsoft YaHei, sans-serif\" font-size=\"11\" fill=\"#93c5fd\">AUTOBOT · INFOGRAPHIC</text>");
        svg.append("<text x=\"76\" y=\"142\" font-family=\"Arial, PingFang SC, Microsoft YaHei, sans-serif\" font-size=\"38\" font-weight=\"700\" fill=\"#ffffff\">")
                .append(escapeXml(truncate(title, 28))).append("</text>");
        svg.append("<text x=\"76\" y=\"182\" font-family=\"Arial, PingFang SC, Microsoft YaHei, sans-serif\" font-size=\"14\" fill=\"#cbd5e1\">")
                .append(escapeXml(truncate(subtitle, 72))).append("</text>");
        svg.append("<rect x=\"76\" y=\"214\" width=\"120\" height=\"38\" rx=\"10\" fill=\"url(#accent)\"/>");
        svg.append("<text x=\"96\" y=\"238\" font-family=\"Arial, sans-serif\" font-size=\"12\" font-weight=\"700\" fill=\"#ffffff\">立即查看</text>");
        svg.append("<rect x=\"210\" y=\"214\" width=\"120\" height=\"38\" rx=\"10\" fill=\"#1e293b\"/>");
        svg.append("<text x=\"230\" y=\"238\" font-family=\"Arial, sans-serif\" font-size=\"12\" fill=\"#e2e8f0\">导出 SVG</text>");
        svg.append("<text x=\"1030\" y=\"74\" text-anchor=\"end\" font-family=\"Arial, sans-serif\" font-size=\"9\" fill=\"#94a3b8\">AutoBot · Generated</text>");

        String[] labels = {"内容模块", "行动项", "交付形态"};
        String[] values = {String.valueOf(sections.size()), String.valueOf(Math.min(4, sections.size())), "SVG"};
        for (int i = 0; i < 3; i++) {
            int x = 40 + i * 380;
            svg.append("<rect x=\"").append(x).append("\" y=\"326\" width=\"360\" height=\"92\" rx=\"16\" fill=\"#ffffff\" stroke=\"#e2e8f0\"/>");
            svg.append("<text x=\"").append(x + 22).append("\" y=\"352\" font-family=\"Arial, PingFang SC, Microsoft YaHei, sans-serif\" font-size=\"11\" fill=\"#64748b\">").append(escapeXml(labels[i])).append("</text>");
            svg.append("<text x=\"").append(x + 22).append("\" y=\"390\" font-family=\"Arial, PingFang SC, Microsoft YaHei, sans-serif\" font-size=\"24\" font-weight=\"700\" fill=\"#0f172a\">").append(escapeXml(values[i])).append("</text>");
            svg.append("<circle cx=\"").append(x + 314).append("\" cy=\"368\" r=\"12\" fill=\"").append(i == 0 ? "#dbeafe" : i == 1 ? "#ecfdf5" : "#fef3c7").append("\"/>");
        }

        int shown = 0;
        for (Section section : sections) {
            if (shown >= 6) {
                break;
            }
            int x = cardX1 + (shown % 3) * 380;
            int y = cardY + (shown / 3) * (cardH + 20);
            String accent = shown % 3 == 0 ? "#2563eb" : shown % 3 == 1 ? "#0f766e" : "#c2410c";
            svg.append("<rect x=\"").append(x).append("\" y=\"").append(y).append("\" width=\"").append(cardW).append("\" height=\"").append(cardH).append("\" rx=\"18\" fill=\"#ffffff\" stroke=\"#e2e8f0\"/>");
            svg.append("<rect x=\"").append(x).append("\" y=\"").append(y).append("\" width=\"6\" height=\"").append(cardH).append("\" rx=\"3\" fill=\"").append(accent).append("\"/>");
            svg.append("<text x=\"").append(x + 26).append("\" y=\"").append(y + 36).append("\" font-family=\"Arial, PingFang SC, Microsoft YaHei, sans-serif\" font-size=\"18\" font-weight=\"700\" fill=\"#0f172a\">").append(escapeXml(truncate(section.heading() == null ? "模块" : section.heading(), 22))).append("</text>");
            int lineY = y + 70;
            int bulletIndex = 0;
            for (String bullet : section.bullets()) {
                if (bulletIndex >= 3) {
                    break;
                }
                svg.append("<circle cx=\"").append(x + 32).append("\" cy=\"").append(lineY - 4).append("\" r=\"3\" fill=\"").append(accent).append("\"/>");
                svg.append("<text x=\"").append(x + 44).append("\" y=\"").append(lineY).append("\" font-family=\"Arial, PingFang SC, Microsoft YaHei, sans-serif\" font-size=\"12\" fill=\"#475569\">").append(escapeXml(truncate(bullet, 42))).append("</text>");
                lineY += 30;
                bulletIndex++;
            }
            shown++;
        }

        int bottomY = cardY + 2 * (cardH + 20) - 10;
        svg.append("<rect x=\"40\" y=\"").append(bottomY).append("\" width=\"1120\" height=\"76\" rx=\"18\" fill=\"#0f172a\"/>");
        svg.append("<text x=\"66\" y=\"").append(bottomY + 30).append("\" font-family=\"Arial, PingFang SC, Microsoft YaHei, sans-serif\" font-size=\"13\" font-weight=\"700\" fill=\"#ffffff\">下一步</text>");
        svg.append("<text x=\"66\" y=\"").append(bottomY + 52).append("\" font-family=\"Arial, PingFang SC, Microsoft YaHei, sans-serif\" font-size=\"11\" fill=\"#94a3b8\">确认范围 · 对齐指标 · 评审排期 · 复盘迭代</text>");
        svg.append("<text x=\"1136\" y=\"").append(bottomY + 42).append("\" text-anchor=\"end\" font-family=\"Arial, sans-serif\" font-size=\"10\" fill=\"#64748b\">AutoBot · 可编辑 SVG</text>");
        svg.append("</svg>");
        return svg.toString();
    }

    
    private boolean isSvgSource(String source) {
        if (source == null || source.isBlank()) {
            return false;
        }
        String lower = source.toLowerCase(Locale.ROOT);
        return lower.contains("<svg") && lower.contains("</svg>");
    }

    /** True when the model already produced a valid document of the target format. */
    private boolean isModelAuthored(DeliverableFormat format, String source) {
        if (source == null || source.isBlank()) {
            return false;
        }
        return switch (format) {
            case HTML -> {
                String lower = source.toLowerCase(Locale.ROOT);
                yield (lower.contains("<!doctype html") || lower.contains("<html"))
                        && lower.contains("</html>");
            }
            case DRAWIO -> source.contains("<mxfile") && source.contains("</mxfile>")
                    && source.contains("<mxGraphModel");
            case EXCALIDRAW -> isExcalidrawJson(source);
            case MERMAID -> isMermaidSource(source);
            case OPEN_DESIGN -> isOpenDesignJson(source);
            case SVG -> isSvgSource(source);
            case PPTX -> source.contains("\n---") || source.startsWith("---");
            case MINDMAP -> isMindMapJson(source);
            case ARCHITECTURE -> isArchitectureJson(source);
            case MARKDOWN -> !isDeterministicBoilerplate(source);
        };
    }

    private String cleanTitle(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String cleaned = raw.strip()
                .replaceFirst("^#{1,6}\\s*", "")
                .replaceFirst("^[-*+]\\s*", "")
                .strip();
        return cleaned.isBlank() ? null : cleaned;
    }

    private String firstMeaningfulLine(String text) {
        if (text == null) {
            return null;
        }
        for (String line : text.split("\n")) {
            String cleaned = cleanTitle(line);
            if (cleaned != null && !cleaned.matches("^[#>\\s]*$")) {
                return cleaned;
            }
        }
        return null;
    }

    private static String truncate(String value, int max) {
        if (value == null) {
            return "";
        }
        String cleaned = value.strip();
        return cleaned.length() <= max ? cleaned : cleaned.substring(0, Math.max(0, max - 3)) + "...";
    }

    private static String escapeHtml(String value) {
        if (value == null) {
            return "";
        }
        return value.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
                .replace("\"", "&quot;").replace("'", "&#39;");
    }

    private static String escapeXml(String value) {
        return escapeHtml(value);
    }

    private static String slugId(String value) {
        String slug = Texts.slug(value == null ? "deliverable" : value);
        return slug.length() > 40 ? slug.substring(0, 40) : slug;
    }
}