package com.example.grokbot.tool.executor.deliverable;

import com.example.grokbot.artifact.domain.Artifact;
import com.example.grokbot.common.util.JsonUtils;
import com.example.grokbot.common.util.Texts;
import com.example.grokbot.deliverable.architecture.ArchitectureDocument;
import com.example.grokbot.deliverable.mermaid.MermaidSyntaxChecker;
import com.example.grokbot.deliverable.mindmap.MindMapCodec;
import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import javax.xml.parsers.DocumentBuilderFactory;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

/** Local (in-process) validation and preview metadata for the four deliverable formats. */
public final class DeliverableFormatSupport {

    private DeliverableFormatSupport() {
    }

    public record Preview(String format, boolean valid, String message, String title,
            String summary, Map<String, Object> details) {
    }

    public static boolean isTextMime(String mimeType) {
        if (mimeType == null) {
            return false;
        }
        String mime = mimeType.toLowerCase(Locale.ROOT);
        return mime.startsWith("text/") || mime.contains("json") || mime.contains("xml")
                || mime.contains("yaml") || mime.contains("markdown")
                || mime.contains("jgraph") || mime.contains("drawio")
                || mime.contains("excalidraw") || mime.contains("mxfile");
    }

    public static String detectFormat(Artifact artifact) {
        if (artifact == null) {
            return "unknown";
        }
        Object explicit = artifact.metadata() == null ? null
                : artifact.metadata().get("deliverableFormat");
        String name = artifact.name() == null ? "" : artifact.name().toLowerCase(Locale.ROOT);
        String mime = artifact.mimeType() == null ? "" : artifact.mimeType().toLowerCase(Locale.ROOT);
        // Explicit file extensions win over fuzzy name keywords. A draw.io file named
        // "tokyo-3day-mindmap.drawio" or a Markdown file named "tokyo-3day-mindmap.md" must not be
        // mistaken for the mind map format just because its name contains "mindmap".
        if (name.endsWith(".pptx") || mime.contains("presentationml")) {
            return "pptx";
        }
        if (name.endsWith(".html") || name.endsWith(".htm")) {
            return "html";
        }
        if (name.endsWith(".md") || name.endsWith(".markdown")) {
            return "markdown";
        }
        if (name.endsWith(".drawio") || name.endsWith(".xml") || mime.contains("jgraph")
                || mime.contains("drawio")) {
            return "drawio";
        }
        if (name.endsWith(".excalidraw") || mime.contains("excalidraw")) {
            return "excalidraw";
        }
        if (name.endsWith(".svg") || mime.contains("svg")) {
            return "svg";
        }
        if (name.endsWith(".mmd") || name.endsWith(".mermaid") || mime.contains("mermaid")) {
            return "mermaid";
        }
        if (name.endsWith(".mindmap.json") || mime.contains("mindmap")) {
            return "mindmap";
        }
        if (name.endsWith(".architecture.json") || mime.contains("architecture")) {
            return "architecture";
        }
        if (explicit != null && !String.valueOf(explicit).isBlank()) {
            return String.valueOf(explicit).toLowerCase(Locale.ROOT);
        }
        if (mime.contains("html") || mime.contains("markdown")) {
            return mime.contains("html") ? "html" : "markdown";
        }
        if (name.contains("mindmap") || name.contains("mind-map")) {
            return "mindmap";
        }
        if (name.contains("architecture") || name.contains("arch-diagram")) {
            return "architecture";
        }
        if (name.contains("open-design") || name.contains("opendesign")
                || mime.contains("opendesign")) {
            return "open-design";
        }
        return "unknown";
    }

    public static Preview inspect(String format, String content) {
        String normalized = format == null ? "" : format.trim().toLowerCase(Locale.ROOT);
        String text = content == null ? "" : content;
        return switch (normalized) {
            case "html" -> inspectHtml(text);
            case "markdown" -> inspectMarkdown(text);
            case "mindmap" -> inspectMindmap(text);
            case "architecture" -> inspectArchitecture(text);
            case "drawio" -> inspectDrawio(text);
            case "excalidraw" -> inspectExcalidraw(text);
            case "mermaid" -> inspectMermaid(text);
            case "open-design" -> inspectOpenDesign(text);
            case "svg" -> inspectSvg(text);
            case "pptx" -> inspectPptx(text);
            default -> new Preview(normalized.isBlank() ? "unknown" : normalized, false,
                    "Unsupported deliverable format (html|markdown|mindmap|architecture|drawio|"
                            + "excalidraw|mermaid|open-design|svg|pptx)",
                    "", "无法识别格式", Map.of());
        };
    }

    private static Preview inspectHtml(String text) {
        String lower = text.toLowerCase(Locale.ROOT);
        boolean valid = lower.contains("<html") || lower.contains("<!doctype html")
                || lower.contains("<body");
        String title = firstMatch(text, "(?is)<title[^>]*>(.*?)</title>");
        if (title == null) {
            title = firstMatch(text, "(?is)<h1[^>]*>(.*?)</h1>");
        }
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("bytes", text.getBytes(StandardCharsets.UTF_8).length);
        details.put("hasScript", lower.contains("<script"));
        details.put("hasStyle", lower.contains("<style"));
        details.put("tagCount", countMatches(text, "<[a-zA-Z][^>]*>"));
        return new Preview("html", valid,
                valid ? "HTML structure detected" : "HTML must contain <html>, <!doctype html> or <body>",
                stripTags(title), "本地 HTML 预览可用，脚本在预览沙箱中禁用", details);
    }

    private static Preview inspectMarkdown(String text) {
        String title = null;
        int headings = 0;
        for (String line : text.split("\n", -1)) {
            String value = line.strip();
            if (value.matches("^#{1,6}\s+.*")) {
                headings++;
                if (title == null) {
                    title = value.replaceFirst("^#{1,6}\s+", "").strip();
                }
            }
        }
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("headings", headings);
        details.put("bytes", text.getBytes(StandardCharsets.UTF_8).length);
        details.put("lines", text.split("\n", -1).length);
        return new Preview("markdown", !text.isBlank(),
                text.isBlank() ? "Markdown content is empty" : "Markdown document detected",
                title, "本地 Markdown 渲染可用", details);
    }

    private static Preview inspectMindmap(String text) {
        try {
            MindMapCodec.Document document = MindMapCodec.parse(text, "思维导图");
            Map<String, Object> details = new LinkedHashMap<>();
            details.put("topics", document.topicCount());
            details.put("depth", document.depth());
            details.put("relationships", document.relationships().size());
            details.put("layout", document.layout());
            details.put("bytes", text.getBytes(StandardCharsets.UTF_8).length);
            return new Preview("mindmap", document.topicCount() > 0,
                    document.topicCount() > 0 ? "Mind map JSON detected" : "Mind map has no topics",
                    document.title(),
                    "本地思维导图预览可用（中心主题 / 分支 / 备注 / 标记，XMind 风格）", details);
        } catch (Exception error) {
            return new Preview("mindmap", false,
                    "Invalid mind map JSON: " + error.getMessage(), "", "JSON 解析失败", Map.of());
        }
    }

    private static Preview inspectArchitecture(String text) {
        try {
            ArchitectureDocument document = ArchitectureDocument.parse(text, "系统架构图");
            Map<String, Object> details = new LinkedHashMap<>();
            details.put("groups", document.groups().size());
            details.put("nodes", document.nodes().size());
            details.put("edges", document.edges().size());
            details.put("theme", document.style().theme());
            details.put("layout", document.style().layout());
            details.put("bytes", text.getBytes(StandardCharsets.UTF_8).length);
            return new Preview("architecture", true,
                    "Architecture diagram JSON detected", document.title(),
                    "本地架构图预览可用（分层/SVG，支持导出 draw.io 继续编辑）", details);
        } catch (Exception error) {
            return new Preview("architecture", false,
                    "Invalid architecture JSON: " + error.getMessage(), "",
                    "JSON 解析失败", Map.of());
        }
    }

    private static Preview inspectDrawio(String text) {
        try {
            DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
            factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
            factory.setFeature("http://xml.org/sax/features/external-general-entities", false);
            factory.setFeature("http://xml.org/sax/features/external-parameter-entities", false);
            factory.setExpandEntityReferences(false);
            Document document = factory.newDocumentBuilder()
                    .parse(new ByteArrayInputStream(text.getBytes(StandardCharsets.UTF_8)));
            Element root = document.getDocumentElement();
            String rootName = root == null ? "" : root.getTagName().toLowerCase(Locale.ROOT);
            boolean valid = rootName.contains("mxfile") || rootName.contains("mxgraphmodel")
                    || rootName.contains("mxgraph");
            int cells = 0;
            int vertices = 0;
            int edges = 0;
            String title = root == null ? "" : root.getAttribute("name");
            NodeList all = document.getElementsByTagName("*");
            for (int i = 0; i < all.getLength(); i++) {
                Element element = (Element) all.item(i);
                if ("mxCell".equals(element.getTagName())) {
                    cells++;
                    if ("1".equals(element.getAttribute("vertex"))) {
                        vertices++;
                        if (title == null || title.isBlank()) {
                            title = element.getAttribute("value");
                        }
                    } else if ("1".equals(element.getAttribute("edge"))) {
                        edges++;
                    }
                }
            }
            Map<String, Object> details = new LinkedHashMap<>();
            details.put("cells", cells);
            details.put("vertices", vertices);
            details.put("edges", edges);
            details.put("root", rootName);
            return new Preview("drawio", valid,
                    valid ? "draw.io mxfile XML detected" : "Root must be mxfile/mxGraphModel",
                    stripTags(title), "本地 draw.io 图形预览可用（无需外部 Viewer）", details);
        } catch (Exception error) {
            return new Preview("drawio", false,
                    "Invalid draw.io XML: " + error.getMessage(), "", "XML 解析失败", Map.of());
        }
    }

    @SuppressWarnings("unchecked")
    private static Preview inspectExcalidraw(String text) {
        try {
            var node = JsonUtils.read(text);
            var elements = node.path("elements");
            boolean valid = node.isObject() && (elements.isArray()
                    || text.toLowerCase(Locale.ROOT).contains("excalidraw"));
            int count = elements.isArray() ? elements.size() : 0;
            String title = "";
            if (elements.isArray()) {
                for (var element : elements) {
                    String value = element.path("text").asText("");
                    if (!value.isBlank()) {
                        title = value;
                        break;
                    }
                }
            }
            Map<String, Object> details = new LinkedHashMap<>();
            details.put("elements", count);
            details.put("type", node.path("type").asText(""));
            details.put("bytes", text.getBytes(StandardCharsets.UTF_8).length);
            return new Preview("excalidraw", valid,
                    valid ? "Excalidraw JSON detected" : "Expected an Excalidraw JSON object with elements[]",
                    title, "本地 Excalidraw 白板预览可用（无需外部库）", details);
        } catch (Exception error) {
            return new Preview("excalidraw", false,
                    "Invalid Excalidraw JSON: " + error.getMessage(), "", "JSON 解析失败", Map.of());
        }
    }

    private static Preview inspectMermaid(String text) {
        MermaidSyntaxChecker.Result result = MermaidSyntaxChecker.check(text);
        String title = firstMatch(text, "(?im)^\\s*title:\\s*(.+)$");
        Map<String, Object> details = new LinkedHashMap<>(result.metrics());
        details.put("lines", text.lines().count());
        details.put("syntaxErrors", result.issues().size());
        details.put("hints", result.issues().stream().limit(5)
                .map(issue -> "line " + issue.line() + ": " + issue.message() + " — "
                        + issue.hint())
                .toList());
        return new Preview("mermaid", result.valid(), result.summary(), title,
                "本地 Mermaid 渲染可用", details);
    }

    @SuppressWarnings("unchecked")
    private static Preview inspectOpenDesign(String text) {
        try {
            var node = JsonUtils.read(text);
            var elements = node.path("elements");
            boolean valid = elements.isArray() && (node.path("type").asText("").contains("design")
                    || node.path("canvas").isObject());
            Map<String, Object> details = new LinkedHashMap<>();
            details.put("elements", elements.isArray() ? elements.size() : 0);
            details.put("canvas", node.path("canvas").isObject());
            return new Preview("open-design", valid,
                    valid ? "Open Design JSON detected" : "Expected type=open-design and elements[]",
                    node.path("title").asText(""), "本地 Open Design SVG 预览可用", details);
        } catch (Exception error) {
            return new Preview("open-design", false,
                    "Invalid Open Design JSON: " + error.getMessage(), "", "JSON 解析失败", Map.of());
        }
    }

    private static Preview inspectPptx(String text) {
        int slideCount = 0;
        for (String line : text.split("\n", -1)) {
            if (line.strip().matches("^---+$")) {
                slideCount++;
            }
        }
        slideCount += text.isBlank() ? 0 : 1;
        String title = firstMatch(text, "(?m)^#\\s+(.+)$");
        int headings = countMatches(text, "(?m)^##\\s+.*$");
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("slides", slideCount);
        details.put("headings", headings);
        details.put("bytes", text.getBytes(StandardCharsets.UTF_8).length);
        boolean valid = !text.isBlank() && (headings > 0 || slideCount > 1);
        return new Preview("pptx", valid,
                valid ? "PowerPoint deck outline detected" : "PPTX outline is empty",
                title, "本地卡片式大纲预览；下载 .pptx 后用 PowerPoint/WPS 打开", details);
    }

    private static Preview inspectSvg(String text) {
        String lower = text == null ? "" : text.toLowerCase(Locale.ROOT);
        boolean valid = lower.contains("<svg") && lower.contains("</svg>");
        String title = firstMatch(text, "(?is)<title[^>]*>(.*?)</title>");
        if (title == null) {
            title = firstMatch(text, "(?is)<text[^>]*>(.*?)</text>");
        }
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("bytes", text == null ? 0 : text.getBytes(java.nio.charset.StandardCharsets.UTF_8).length);
        details.put("elements", countMatches(text, "<(rect|circle|ellipse|path|line|polygon|polyline|text)\\b"));
        details.put("viewBox", firstMatch(text, "(?is)viewBox=\"([^\"]+)\""));
        return new Preview("svg", valid,
                valid ? "SVG vector document detected" : "Expected <svg ...> ... </svg>",
                title, "本地 SVG 渲染可用", details);
    }

    private static String firstMatch(String text, String regex) {
        var matcher = java.util.regex.Pattern.compile(regex).matcher(text);
        return matcher.find() ? matcher.group(1) : null;
    }

    private static int countMatches(String text, String regex) {
        var matcher = java.util.regex.Pattern.compile(regex).matcher(text);
        int count = 0;
        while (matcher.find()) {
            count++;
        }
        return count;
    }

    private static String stripTags(String value) {
        if (value == null) {
            return "";
        }
        return Texts.truncate(value.replaceAll("<[^>]+>", " ").replaceAll("\s+", " ").strip(), 120);
    }
}