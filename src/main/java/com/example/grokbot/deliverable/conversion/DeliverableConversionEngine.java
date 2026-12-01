package com.example.grokbot.deliverable.conversion;

import com.example.grokbot.common.util.JsonUtils;
import com.example.grokbot.common.util.Texts;
import com.example.grokbot.deliverable.architecture.ArchitectureDocument;
import com.example.grokbot.deliverable.architecture.ArchitectureDrawioExporter;
import com.example.grokbot.deliverable.architecture.ArchitectureSvgRenderer;
import com.example.grokbot.deliverable.mindmap.MindMapCodec;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.stereotype.Component;

/**
 * Local format-to-format converters between existing deliverables. No LLM call is needed:
 * Markdown outlines become XMind-style mind maps or draw.io/Excalidraw diagrams, mind maps convert
 * back to Markdown, Mermaid diagrams become draw.io/Excalidraw diagrams, and HTML pages become
 * Open Design JSON canvases. PowerPoint conversions ({@code markdown -> pptx}, {@code pptx ->
 * markdown}) are binary and are handled by the conversion service, which delegates rendering to
 * {@code PptxRenderer}/{@code PptxMarkdownReader}.
 */
@Component
public class DeliverableConversionEngine {

    public record Converted(String targetFormat, String content, String title) {
    }

    private static final Pattern HTML_TITLE = Pattern.compile("(?is)<title[^>]*>(.*?)</title>");
    private static final Pattern HTML_H1 = Pattern.compile("(?is)<h1[^>]*>(.*?)</h1>");
    private static final Pattern HTML_H2 = Pattern.compile("(?is)<h2[^>]*>(.*?)</h2>");
    private static final Pattern HTML_P = Pattern.compile("(?is)<p[^>]*>(.*?)</p>");
    private static final Pattern HTML_LI = Pattern.compile("(?is)<li[^>]*>(.*?)</li>");
    private static final Pattern HTML_BUTTON = Pattern.compile("(?is)<button[^>]*>(.*?)</button>");

    public boolean supports(String sourceFormat, String targetFormat) {
        String source = normalize(sourceFormat);
        String target = normalize(targetFormat);
        return switch (source) {
            case "markdown" -> "drawio".equals(target) || "excalidraw".equals(target)
                    || "mindmap".equals(target) || "pptx".equals(target);
            case "mindmap" -> "markdown".equals(target) || "drawio".equals(target)
                    || "excalidraw".equals(target);
            case "architecture" -> "drawio".equals(target) || "svg".equals(target);
            case "pptx" -> "markdown".equals(target);
            case "mermaid" -> "drawio".equals(target) || "excalidraw".equals(target);
            case "html" -> "open-design".equals(target);
            default -> false;
        };
    }

    public List<String> targets(String sourceFormat) {
        String source = normalize(sourceFormat);
        return switch (source) {
            case "markdown" -> List.of("mindmap", "pptx", "drawio", "excalidraw");
            case "mindmap" -> List.of("markdown", "drawio", "excalidraw");
            case "architecture" -> List.of("drawio", "svg");
            case "pptx" -> List.of("markdown");
            case "mermaid" -> List.of("drawio", "excalidraw");
            case "html" -> List.of("open-design");
            default -> List.of();
        };
    }

    public Converted convert(String sourceFormat, String targetFormat, String content, String title) {
        String source = normalize(sourceFormat);
        String target = normalize(targetFormat);
        String effectiveTitle = Texts.isBlank(title) ? "转换交付物" : title.strip();
        if ("html".equals(source) && "open-design".equals(target)) {
            return new Converted(target, htmlToOpenDesign(content, effectiveTitle), effectiveTitle);
        }
        if ("markdown".equals(source) && "mindmap".equals(target)) {
            MindMapCodec.Document document = MindMapCodec.fromMarkdown(content, effectiveTitle);
            return new Converted(target, MindMapCodec.toJson(document), document.title());
        }
        if ("markdown".equals(source)
                && ("drawio".equals(target) || "excalidraw".equals(target))) {
            MindMapCodec.Document document = MindMapCodec.fromMarkdown(content, effectiveTitle);
            return new Converted(target,
                    "excalidraw".equals(target) ? MindMapCodec.toExcalidraw(document)
                            : MindMapCodec.toDrawio(document),
                    document.title());
        }
        if ("mindmap".equals(source)) {
            MindMapCodec.Document document = MindMapCodec.parse(content, effectiveTitle);
            if ("markdown".equals(target)) {
                return new Converted(target, MindMapCodec.toMarkdown(document), document.title());
            }
            if ("drawio".equals(target) || "excalidraw".equals(target)) {
                return new Converted(target,
                        "excalidraw".equals(target) ? MindMapCodec.toExcalidraw(document)
                                : MindMapCodec.toDrawio(document),
                        document.title());
            }
        }
        if ("architecture".equals(source)) {
            ArchitectureDocument document = ArchitectureDocument.parse(content, effectiveTitle);
            if ("drawio".equals(target)) {
                return new Converted(target, ArchitectureDrawioExporter.render(document),
                        document.title());
            }
            if ("svg".equals(target)) {
                return new Converted(target, ArchitectureSvgRenderer.render(document),
                        document.title());
            }
        }
        if ("mermaid".equals(source)
                && ("drawio".equals(target) || "excalidraw".equals(target))) {
            MermaidModel model = parseMermaid(content, effectiveTitle);
            return new Converted(target,
                    "excalidraw".equals(target) ? mermaidExcalidraw(model)
                            : mermaidDrawio(model),
                    model.title());
        }
        throw new IllegalArgumentException("Unsupported conversion: " + source + " -> " + target);
    }

    // ------------------------------------------------------------------
    // Markdown -> mind map
    // ------------------------------------------------------------------

    // ------------------------------------------------------------------
    // Mermaid -> draw.io / Excalidraw
    // ------------------------------------------------------------------

    private record MermaidNode(String id, String label, String shape) {
    }

    private record MermaidEdge(String from, String to, String label) {
    }

    private record MermaidMessage(String from, String to, String label) {
    }

    private record MermaidModel(String title, String type, List<MermaidNode> nodes,
            List<MermaidEdge> edges, List<String> participants, List<MermaidMessage> messages) {
    }

    private MermaidModel parseMermaid(String content, String fallbackTitle) {
        String text = stripMermaidFrontmatter(content).replace("\r\n", "\n").replace('\r', '\n');
        List<String> lines = text.lines().map(String::strip)
                .filter(line -> !line.isBlank() && !line.startsWith("%%")).toList();
        String title = fallbackTitle;
        String first = lines.isEmpty() ? "" : lines.get(0).toLowerCase(Locale.ROOT);
        if (first.startsWith("sequencediagram")) {
            List<String> participants = new ArrayList<>();
            List<MermaidMessage> messages = new ArrayList<>();
            for (String line : lines.subList(1, lines.size())) {
                Matcher participant = Pattern.compile("^(?:participant|actor)\\s+(\\S+)(?:\\s+as\\s+(.+))?$", Pattern.CASE_INSENSITIVE).matcher(line);
                if (participant.matches()) {
                    String label = participant.group(2) == null ? participant.group(1) : participant.group(2).strip();
                    if (!participants.contains(label)) participants.add(label);
                    continue;
                }
                Matcher message = Pattern.compile("^(\\S+)\\s*(?:-->>|->>|-->|->|--x|-x)\\s*(\\S+)\\s*:\\s*(.+)$").matcher(line);
                if (message.matches()) {
                    messages.add(new MermaidMessage(message.group(1), message.group(2), message.group(3).strip()));
                    if (!participants.contains(message.group(1))) participants.add(message.group(1));
                    if (!participants.contains(message.group(2))) participants.add(message.group(2));
                }
            }
            return new MermaidModel(title, "sequence", List.of(), List.of(),
                    List.copyOf(participants), List.copyOf(messages));
        }
        if (first.startsWith("flowchart") || first.startsWith("graph ")) {
            Map<String, MermaidNode> nodes = new LinkedHashMap<>();
            List<MermaidEdge> edges = new ArrayList<>();
            for (String line : lines.subList(1, lines.size())) {
                if (line.startsWith("class ") || line.startsWith("style ") || line.startsWith("subgraph")
                        || line.equals("end") || line.startsWith("linkStyle") || line.startsWith("direction")) {
                    continue;
                }
                String label = null;
                Matcher labelMatcher = Pattern.compile("\\|([^|]*)\\|").matcher(line);
                if (labelMatcher.find()) {
                    label = labelMatcher.group(1).strip();
                }
                String cleaned = line.replaceAll("\\|([^|]*)\\|", " ");
                String[] parts = cleaned.split("\\s*(?:-->|---|-.->|==>|->)\\s*");
                if (parts.length >= 2) {
                    for (int i = 0; i + 1 < parts.length; i++) {
                        String fromId = nodeId(parts[i], nodes);
                        String toId = nodeId(parts[i + 1], nodes);
                        if (fromId != null && toId != null) {
                            edges.add(new MermaidEdge(fromId, toId, label));
                        }
                    }
                } else {
                    nodeId(line, nodes);
                }
            }
            return new MermaidModel(title, "flowchart", List.copyOf(nodes.values()),
                    List.copyOf(edges), List.of(), List.of());
        }
        // Generic fallback: one text node per source line, still convertible.
        List<MermaidNode> nodes = new ArrayList<>();
        for (int i = 0; i < Math.min(lines.size(), 12); i++) {
            nodes.add(new MermaidNode("line-" + i, lines.get(i), "rect"));
        }
        return new MermaidModel(title, "generic", List.copyOf(nodes), List.of(), List.of(), List.of());
    }

    private String nodeId(String token, Map<String, MermaidNode> nodes) {
        String value = token.strip();
        Matcher matcher = Pattern.compile("^([A-Za-z0-9_]+)(?:\\[\\[?([^\\]]*?)\\]?\\]|\\{([^}]*)\\}|\\(([^)]*)\\)|>([^\\]]*)\\])?$").matcher(value);
        if (!matcher.matches()) {
            return null;
        }
        String id = matcher.group(1);
        String label = matcher.group(2) != null ? matcher.group(2)
                : matcher.group(3) != null ? matcher.group(3)
                : matcher.group(4) != null ? matcher.group(4)
                : matcher.group(5) != null ? matcher.group(5) : id;
        String shape = matcher.group(3) != null ? "rhombus" : "rect";
        nodes.putIfAbsent(id, new MermaidNode(id, label, shape));
        return id;
    }

    private String mermaidDrawio(MermaidModel model) {
        if ("sequence".equals(model.type())) {
            return mermaidSequenceDrawio(model);
        }
        StringBuilder xml = new StringBuilder("<mxfile><diagram id=\"converted-mermaid\" name=\"")
                .append(escape(model.title())).append("\"><mxGraphModel><root><mxCell id=\"0\"/>")
                .append("<mxCell id=\"1\" parent=\"0\"/>");
        Map<String, int[]> positions = new LinkedHashMap<>();
        int index = 0;
        for (MermaidNode node : model.nodes()) {
            int x = 60 + (index % 4) * 240;
            int y = 60 + (index / 4) * 110;
            positions.put(node.id(), new int[]{x, y});
            String fill = "rhombus".equals(node.shape()) ? "#fef3c7" : "#eef2ff";
            String shape = "rhombus".equals(node.shape())
                    ? "rhombus;whiteSpace=wrap;html=1;fillColor=" + fill + ";strokeColor=#d97706;"
                    : "rounded=1;whiteSpace=wrap;html=1;fillColor=" + fill + ";strokeColor=#6366f1;";
            xml.append("<mxCell id=\"").append(escape(node.id())).append("\" value=\"")
                    .append(escape(node.label())).append("\" style=\"").append(shape)
                    .append("\" vertex=\"1\" parent=\"1\"><mxGeometry x=\"").append(x)
                    .append("\" y=\"").append(y).append("\" width=\"180\" height=\"50\" as=\"geometry\"/></mxCell>");
            index++;
        }
        int edgeIndex = 0;
        for (MermaidEdge edge : model.edges()) {
            int[] from = positions.get(edge.from());
            int[] to = positions.get(edge.to());
            if (from == null || to == null) continue;
            xml.append("<mxCell id=\"edge-").append(edgeIndex++).append("\" value=\"")
                    .append(escape(edge.label() == null ? "" : edge.label()))
                    .append("\" style=\"endArrow=classic;html=1;strokeColor=#475569;\" edge=\"1\" parent=\"1\">")
                    .append("<mxGeometry relative=\"1\" as=\"geometry\"><mxPoint x=\"").append(from[0] + 90)
                    .append("\" y=\"").append(from[1] + 25).append("\" as=\"sourcePoint\"/><mxPoint x=\"")
                    .append(to[0] + 90).append("\" y=\"").append(to[1] + 25)
                    .append("\" as=\"targetPoint\"/></mxGeometry></mxCell>");
        }
        xml.append("</root></mxGraphModel></diagram></mxfile>");
        return xml.toString();
    }

    private String mermaidSequenceDrawio(MermaidModel model) {
        int height = 200 + model.messages().size() * 55;
        StringBuilder xml = new StringBuilder("<mxfile><diagram id=\"converted-mermaid-seq\" name=\"")
                .append(escape(model.title())).append("\"><mxGraphModel><root><mxCell id=\"0\"/>")
                .append("<mxCell id=\"1\" parent=\"0\"/>");
        Map<String, Integer> centers = new LinkedHashMap<>();
        for (int i = 0; i < model.participants().size(); i++) {
            String label = model.participants().get(i);
            int x = 40 + i * 210;
            centers.put(label, x + 90);
            xml.append("<mxCell id=\"actor-").append(i).append("\" value=\"").append(escape(label))
                    .append("\" style=\"rounded=1;whiteSpace=wrap;html=1;fillColor=#eef2ff;strokeColor=#6366f1;\" vertex=\"1\" parent=\"1\">")
                    .append("<mxGeometry x=\"").append(x).append("\" y=\"20\" width=\"180\" height=\"42\" as=\"geometry\"/></mxCell>");
            xml.append("<mxCell id=\"life-").append(i).append("\" value=\"\" style=\"endArrow=none;dashed=1;strokeColor=#94a3b8;\" edge=\"1\" parent=\"1\">")
                    .append("<mxGeometry relative=\"1\" as=\"geometry\"><mxPoint x=\"").append(x + 90)
                    .append("\" y=\"62\" as=\"sourcePoint\"/><mxPoint x=\"").append(x + 90)
                    .append("\" y=\"").append(height - 30).append("\" as=\"targetPoint\"/></mxGeometry></mxCell>");
        }
        int row = 0;
        for (MermaidMessage message : model.messages()) {
            Integer from = centers.get(message.from());
            Integer to = centers.get(message.to());
            if (from == null || to == null) continue;
            int y = 100 + row * 55;
            xml.append("<mxCell id=\"msg-").append(row).append("\" value=\"").append(escape(message.label()))
                    .append("\" style=\"endArrow=classic;html=1;strokeColor=#475569;\" edge=\"1\" parent=\"1\">")
                    .append("<mxGeometry relative=\"1\" as=\"geometry\"><mxPoint x=\"").append(from)
                    .append("\" y=\"").append(y).append("\" as=\"sourcePoint\"/><mxPoint x=\"").append(to)
                    .append("\" y=\"").append(y).append("\" as=\"targetPoint\"/></mxGeometry></mxCell>");
            row++;
        }
        xml.append("</root></mxGraphModel></diagram></mxfile>");
        return xml.toString();
    }

    private String mermaidExcalidraw(MermaidModel model) {
        List<Map<String, Object>> elements = new ArrayList<>();
        long seed = 200;
        if ("sequence".equals(model.type())) {
            Map<String, Integer> centers = new LinkedHashMap<>();
            for (int i = 0; i < model.participants().size(); i++) {
                int x = 40 + i * 220;
                centers.put(model.participants().get(i), x + 110);
                Map<String, Object> rect = excalidrawElement("rectangle", "p-" + i, x, 30, 200, 48, seed++);
                rect.put("backgroundColor", "#eef2ff");
                elements.add(rect);
                Map<String, Object> text = excalidrawElement("text", "pt-" + i, x + 10, 46, 180, 24, seed++);
                text.put("text", model.participants().get(i));
                text.put("fontSize", 14);
                elements.add(text);
            }
            for (int i = 0; i < model.messages().size(); i++) {
                MermaidMessage message = model.messages().get(i);
                Integer from = centers.get(message.from());
                Integer to = centers.get(message.to());
                if (from == null || to == null) continue;
                int y = 120 + i * 60;
                Map<String, Object> arrow = excalidrawElement("arrow", "m-" + i, from, y,
                        to - from, 0, seed++);
                arrow.put("points", List.of(List.of(0, 0), List.of(to - from, 0)));
                elements.add(arrow);
                Map<String, Object> text = excalidrawElement("text", "mt-" + i,
                        Math.min(from, to), y - 24, Math.abs(to - from), 20, seed++);
                text.put("text", message.label());
                text.put("fontSize", 12);
                elements.add(text);
            }
        } else {
            Map<String, int[]> positions = new LinkedHashMap<>();
            for (int i = 0; i < model.nodes().size(); i++) {
                MermaidNode node = model.nodes().get(i);
                int x = 60 + (i % 4) * 260;
                int y = 70 + (i / 4) * 120;
                positions.put(node.id(), new int[]{x, y});
                Map<String, Object> rect = excalidrawElement("rectangle", "n-" + i, x, y, 210, 54, seed++);
                rect.put("backgroundColor", "rhombus".equals(node.shape()) ? "#fef3c7" : "#eef2ff");
                elements.add(rect);
                Map<String, Object> text = excalidrawElement("text", "nt-" + i, x + 10, y + 16, 190, 24, seed++);
                text.put("text", node.label());
                text.put("fontSize", 14);
                elements.add(text);
            }
            for (MermaidEdge edge : model.edges()) {
                int[] from = positions.get(edge.from());
                int[] to = positions.get(edge.to());
                if (from == null || to == null) continue;
                int x1 = from[0] + 105; int y1 = from[1] + 27;
                int x2 = to[0] + 105; int y2 = to[1] + 27;
                Map<String, Object> arrow = excalidrawElement("arrow", "e-" + seed, x1, y1,
                        x2 - x1, y2 - y1, seed++);
                arrow.put("points", List.of(List.of(0, 0), List.of(x2 - x1, y2 - y1)));
                elements.add(arrow);
            }
        }
        return excalidraw(elements, "#f8fafc");
    }

    // ------------------------------------------------------------------
    // HTML -> Open Design
    // ------------------------------------------------------------------

    private String htmlToOpenDesign(String html, String title) {
        String pageTitle = first(HTML_TITLE, html);
        if (pageTitle == null) pageTitle = first(HTML_H1, html);
        if (pageTitle == null) pageTitle = title;
        pageTitle = cleanText(pageTitle);
        List<String> cards = new ArrayList<>();
        Matcher h2 = HTML_H2.matcher(html);
        while (h2.find() && cards.size() < 6) {
            String heading = cleanText(h2.group(1));
            if (!heading.isBlank()) cards.add(heading);
        }
        if (cards.isEmpty()) {
            Matcher h1 = HTML_H1.matcher(html);
            while (h1.find() && cards.size() < 6) {
                String heading = cleanText(h1.group(1));
                if (!heading.isBlank()) cards.add(heading);
            }
        }
        List<String> bullets = new ArrayList<>();
        Matcher li = HTML_LI.matcher(html);
        while (li.find() && bullets.size() < 18) {
            String value = cleanText(li.group(1));
            if (!value.isBlank()) bullets.add(value);
        }
        List<String> buttons = new ArrayList<>();
        Matcher button = HTML_BUTTON.matcher(html);
        while (button.find() && buttons.size() < 3) {
            String value = cleanText(button.group(1));
            if (!value.isBlank()) buttons.add(value);
        }
        Map<String, Object> root = new LinkedHashMap<>();
        root.put("type", "open-design");
        root.put("version", "1.0");
        root.put("title", pageTitle);
        root.put("canvas", Map.of("width", 1200, "height", 860, "background", "#f8fafc"));
        root.put("theme", Map.of("primary", "#2563eb", "text", "#0f172a", "muted", "#64748b",
                "surface", "#ffffff", "border", "#cbd5e1"));
        List<Map<String, Object>> elements = new ArrayList<>();
        elements.add(element("rect", 40, 24, 1120, 86, Map.of("fill", "#ffffff",
                "stroke", "#cbd5e1", "radius", 16)));
        elements.add(element("text", 72, 52, 900, 34, Map.of("text", pageTitle,
                "fontSize", 26, "weight", 700, "color", "#0f172a")));
        elements.add(element("text", 72, 88, 1000, 20, Map.of("text",
                "Converted from HTML · Open Design", "fontSize", 13, "color", "#64748b")));
        int y = 140;
        int index = 0;
        for (String heading : cards) {
            int x = 40 + (index % 3) * 376;
            if (index % 3 == 0 && index > 0) y += 200;
            elements.add(element("rect", x, y, 356, 180, Map.of("fill", "#ffffff",
                    "stroke", "#cbd5e1", "radius", 14)));
            elements.add(element("text", x + 22, y + 20, 312, 26, Map.of("text", heading,
                    "fontSize", 18, "weight", 700, "color", "#0f172a")));
            int bulletY = y + 58;
            int count = 0;
            for (String bullet : bullets) {
                if (count >= 4) break;
                elements.add(element("text", x + 22, bulletY, 312, 20, Map.of("text", "• " + bullet,
                        "fontSize", 12, "color", "#475569")));
                bulletY += 26;
                count++;
            }
            index++;
        }
        if (cards.isEmpty()) {
            elements.add(element("text", 72, 170, 1000, 28, Map.of("text",
                    "页面内容转换", "fontSize", 22, "weight", 700, "color", "#0f172a")));
        }
        int buttonX = 980;
        for (String buttonText : buttons) {
            elements.add(element("button", buttonX, 50, 140, 40, Map.of("text", buttonText,
                    "fill", "#2563eb")));
            buttonX -= 150;
        }
        root.put("elements", elements);
        try {
            return JsonUtils.mapper().writeValueAsString(root);
        } catch (Exception error) {
            throw new IllegalStateException("Unable to serialize Open Design", error);
        }
    }

    private String cleanText(String value) {
        if (value == null) {
            return "";
        }
        return value.replaceAll("(?is)<script.*?</script>", " ")
                .replaceAll("(?is)<style.*?</style>", " ")
                .replaceAll("<[^>]+>", " ")
                .replace("&nbsp;", " ").replace("&amp;", "&").replace("&lt;", "<")
                .replace("&gt;", ">").replace("&quot;", "\"")
                .replaceAll("\\s+", " ").strip();
    }

    private String first(Pattern pattern, String text) {
        Matcher matcher = pattern.matcher(text);
        return matcher.find() ? matcher.group(1) : null;
    }

    // ------------------------------------------------------------------
    // Shared output helpers
    // ------------------------------------------------------------------

    private Map<String, Object> excalidrawElement(String type, String id, int x, int y,
            int width, int height, long seed) {
        Map<String, Object> element = new LinkedHashMap<>();
        element.put("id", id);
        element.put("type", type);
        element.put("x", x);
        element.put("y", y);
        element.put("width", width);
        element.put("height", height);
        element.put("angle", 0);
        element.put("strokeColor", "#475569");
        element.put("backgroundColor", "transparent");
        element.put("fillStyle", "solid");
        element.put("strokeWidth", 1);
        element.put("strokeStyle", "solid");
        element.put("roughness", 1);
        element.put("opacity", 100);
        element.put("groupIds", List.of());
        element.put("frameId", null);
        element.put("roundness", Map.of("type", 3));
        element.put("seed", seed);
        element.put("version", 1);
        element.put("versionNonce", seed + 1);
        element.put("isDeleted", false);
        element.put("boundElements", List.of());
        element.put("updated", 1);
        element.put("link", null);
        element.put("locked", false);
        return element;
    }

    private String excalidraw(List<Map<String, Object>> elements, String background) {
        Map<String, Object> root = new LinkedHashMap<>();
        root.put("type", "excalidraw");
        root.put("version", 2);
        root.put("source", "AutoBot-converter");
        root.put("elements", elements);
        root.put("appState", Map.of("viewBackgroundColor", background));
        root.put("files", Map.of());
        try {
            return JsonUtils.mapper().writeValueAsString(root);
        } catch (Exception error) {
            throw new IllegalStateException("Unable to serialize Excalidraw", error);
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

    private String stripMermaidFrontmatter(String source) {
        return source.strip().replaceFirst("(?s)^---\\s*\\n.*?\\n---\\s*\\n", "").strip();
    }

    private String normalize(String format) {
        return format == null ? "" : format.trim().toLowerCase(Locale.ROOT);
    }

    private String escape(String value) {
        return value == null ? "" : value.replace("&", "&amp;").replace("<", "&lt;")
                .replace(">", "&gt;").replace("\"", "&quot;").replace("'", "&apos;");
    }
}
