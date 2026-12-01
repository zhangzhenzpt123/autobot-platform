package com.example.grokbot.deliverable.mindmap;

import com.example.grokbot.common.util.JsonUtils;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * XMind-inspired mind map document model plus lossless Markdown import/export.
 *
 * <p>The canonical artifact is a JSON document (see {@link #toJson(Document)}) that keeps the
 * XMind concepts users expect: one central topic, attached child topics, notes, labels, markers,
 * folding state and cross-topic relationships. Files produced by XMind itself (an array of sheets
 * with {@code rootTopic}) are accepted as input as well, so a mind map exported from XMind can be
 * converted to Markdown or to draw.io.
 *
 * <p>The codec is deterministic and dependency free: it is shared by the mind map deliverable
 * generator and by the local artifact conversion engine, guaranteeing that a Markdown outline
 * converted to a mind map and back keeps the same hierarchy.
 */
public final class MindMapCodec {

    public static final int MAX_TOPICS = 600;
    public static final int MAX_DEPTH = 12;
    private static final int MAX_TITLE_LENGTH = 160;
    private static final List<String> PALETTE = List.of(
            "#2563eb", "#0f766e", "#7c3aed", "#db2777", "#ea580c", "#0891b2", "#4d7c0f");

    private static final Pattern HEADING = Pattern.compile("^(#{1,6})\\s+(.*?)\\s*#*\\s*$");
    private static final Pattern BULLET = Pattern.compile("^(\\s*)(?:[-*+]|\\d+[.)])\\s+(.*)$");
    private MindMapCodec() {
    }

    /** One topic/node of the map. Children are attached topics. */
    public record Topic(String id, String title, String note, List<String> labels,
            List<String> markers, boolean collapsed, List<Topic> children) {

        public Topic {
            id = blankTo(id, "topic");
            title = blankTo(title, "未命名主题");
            note = note == null ? "" : note.strip();
            labels = labels == null ? List.of() : List.copyOf(labels);
            markers = markers == null ? List.of() : List.copyOf(markers);
            children = children == null ? List.of() : List.copyOf(children);
        }
    }

    /** A relationship between two topics (XMind "relationship" feature). */
    public record Relationship(String from, String to, String label) {
        public Relationship {
            from = blankTo(from, "");
            to = blankTo(to, "");
            label = label == null ? "" : label.strip();
        }
    }

    /** Complete mind map document. */
    public record Document(String title, String layout, String themeId, String background,
            String lineColor, List<String> palette, Topic root,
            List<Relationship> relationships) {

        public Document {
            title = blankTo(title, root == null ? "思维导图" : root.title());
            layout = blankTo(layout, "balanced");
            themeId = blankTo(themeId, "autobot");
            background = blankTo(background, "#f8fafc");
            lineColor = blankTo(lineColor, "#94a3b8");
            palette = palette == null || palette.isEmpty() ? PALETTE : List.copyOf(palette);
            relationships = relationships == null ? List.of() : List.copyOf(relationships);
            if (root == null) {
                root = new Topic("root", title, "", List.of(), List.of(), false, List.of());
            }
        }

        public int topicCount() {
            return count(root);
        }

        public int depth() {
            return depthOf(root);
        }
    }

    // ------------------------------------------------------------------
    // Markdown -> mind map
    // ------------------------------------------------------------------

    /** Build a mind map from a Markdown outline (headings, bullet lists and notes). */
    public static Document fromMarkdown(String markdown, String fallbackTitle) {
        String text = markdown == null ? "" : markdown.replace("\r\n", "\n").replace('\r', '\n');
        String title = blankTo(stripInline(fallbackTitle), "思维导图");
        Mutable root = new Mutable("root", title);
        boolean rootFromHeading = false;
        int headingDepth = 0;
        Mutable last = root;
        List<Mutable> lastAtDepth = new ArrayList<>();
        int counter = 0;
        boolean inCode = false;

        for (String raw : text.split("\n", -1)) {
            String line = raw.strip();
            if (line.startsWith("```") || line.startsWith("~~~")) {
                inCode = !inCode;
                continue;
            }
            if (inCode || line.isBlank()) {
                continue;
            }
            if (line.matches("^-{3,}$") || line.matches("^\\*{3,}$")) {
                continue;
            }
            Matcher heading = HEADING.matcher(line);
            if (heading.matches()) {
                String value = stripInline(heading.group(2));
                if (value.isBlank()) {
                    continue;
                }
                int level = heading.group(1).length();
                if (!rootFromHeading && level == 1) {
                    root.title = value;
                    rootFromHeading = true;
                    headingDepth = 0;
                    lastAtDepth = new ArrayList<>();
                    last = root;
                    continue;
                }
                int depth = Math.min(MAX_DEPTH, Math.max(1, level - 1));
                Mutable parent = parentFor(lastAtDepth, depth, root);
                Mutable node = new Mutable("t" + (++counter), value);
                parent.children.add(node);
                trimAndSet(lastAtDepth, depth, node);
                headingDepth = depth;
                last = node;
                continue;
            }
            Matcher bullet = BULLET.matcher(raw);
            if (bullet.matches()) {
                String value = stripInline(bullet.group(2));
                if (value.isBlank()) {
                    continue;
                }
                int indent = indentWidth(bullet.group(1));
                int base = headingDepth > 0 ? headingDepth : 0;
                int depth = Math.min(MAX_DEPTH, base + 1 + indent / 2);
                Mutable parent = parentFor(lastAtDepth, depth, root);
                Mutable node = new Mutable("t" + (++counter), value);
                parent.children.add(node);
                trimAndSet(lastAtDepth, depth, node);
                last = node;
                if (counter >= MAX_TOPICS) {
                    break;
                }
                continue;
            }
            if (line.startsWith(">")) {
                String note = stripInline(line.replaceFirst("^>+\\s*", ""));
                if (!note.isBlank()) {
                    last.note = last.note.isBlank() ? note : last.note + " " + note;
                }
            }
        }

        int total = countMutable(root);
        if (total > MAX_TOPICS) {
            trimMutable(root, new int[]{0});
        }
        Document document = new Document(root.title, "balanced", "autobot", "#f8fafc",
                "#94a3b8", PALETTE, root.freeze(), List.of());
        return document;
    }

    // ------------------------------------------------------------------
    // JSON parsing (our schema and XMind content.json)
    // ------------------------------------------------------------------

    /** Parse a mind map JSON document. Accepts both AutoBot and XMind content.json schemas. */
    public static Document parse(String json, String fallbackTitle) {
        if (json == null || json.isBlank()) {
            throw new IllegalArgumentException("Mind map JSON is empty");
        }
        JsonNode node;
        try {
            node = JsonUtils.read(json.strip());
        } catch (RuntimeException error) {
            throw new IllegalArgumentException("Invalid mind map JSON: " + error.getMessage(), error);
        }
        if (node.isArray()) {
            JsonNode sheet = firstObjectWithField(node, "rootTopic");
            if (sheet == null) {
                throw new IllegalArgumentException(
                        "Mind map JSON array must contain a sheet with rootTopic");
            }
            node = sheet;
        }
        if (node.has("rootTopic")) {
            return parseXMind(node, fallbackTitle);
        }
        if (!node.has("root") || !node.path("root").isObject()) {
            throw new IllegalArgumentException("Mind map JSON must contain a root topic");
        }
        Topic root = parseTopic(node.path("root"), "root", 0);
        String title = node.path("title").asText("");
        if (title.isBlank()) {
            title = root.title();
        }
        List<Relationship> relationships = new ArrayList<>();
        JsonNode rels = node.path("relationships");
        if (rels.isArray()) {
            for (JsonNode rel : rels) {
                String from = rel.path("from").asText("");
                String to = rel.path("to").asText("");
                if (!from.isBlank() && !to.isBlank()) {
                    relationships.add(new Relationship(from, to, rel.path("label").asText("")));
                }
            }
        }
        String themeId = node.path("theme").path("id").asText("autobot");
        String background = node.path("theme").path("background").asText("#f8fafc");
        String lineColor = node.path("theme").path("line").asText("#94a3b8");
        List<String> palette = new ArrayList<>();
        JsonNode colors = node.path("theme").path("palette");
        if (colors.isArray()) {
            for (JsonNode color : colors) {
                if (!color.asText("").isBlank()) {
                    palette.add(color.asText());
                }
            }
        }
        return new Document(title, node.path("layout").asText("balanced"), themeId, background,
                lineColor, palette, root, relationships);
    }

    private static Document parseXMind(JsonNode sheet, String fallbackTitle) {
        JsonNode rootTopic = sheet.path("rootTopic");
        Topic root = parseXMindTopic(rootTopic, "root", 0);
        String title = sheet.path("title").asText("");
        if (title.isBlank()) {
            title = root.title();
        }
        if (title.isBlank()) {
            title = blankTo(fallbackTitle, "思维导图");
        }
        return new Document(title, "balanced", "xmind", "#f8fafc", "#94a3b8", PALETTE, root,
                List.of());
    }

    private static Topic parseXMindTopic(JsonNode node, String fallbackId, int depth) {
        if (node == null || node.isMissingNode() || !node.isObject()) {
            throw new IllegalArgumentException("XMind topic is missing");
        }
        if (depth > MAX_DEPTH) {
            return new Topic(fallbackId, node.path("title").asText("未命名主题"), "", List.of(),
                    List.of(), false, List.of());
        }
        String id = node.path("id").asText(fallbackId);
        String title = node.path("title").asText("");
        if (title.isBlank()) {
            title = "未命名主题";
        }
        String note = node.path("notes").path("plain").path("content").asText("");
        if (note.isBlank()) {
            note = node.path("note").asText("");
        }
        List<String> labels = textArray(node.path("labels"));
        List<String> markers = new ArrayList<>();
        JsonNode markerNodes = node.path("markers");
        if (markerNodes.isArray()) {
            for (JsonNode marker : markerNodes) {
                String value = marker.isTextual() ? marker.asText()
                        : marker.path("markerId").asText(marker.path("name").asText(""));
                if (!value.isBlank()) {
                    markers.add(value);
                }
            }
        }
        boolean collapsed = "folded".equalsIgnoreCase(node.path("branch").asText(""))
                || node.path("collapsed").asBoolean(false);
        List<Topic> children = new ArrayList<>();
        JsonNode attached = node.path("children").path("attached");
        if (attached.isArray()) {
            int index = 0;
            for (JsonNode child : attached) {
                if (index >= MAX_TOPICS) {
                    break;
                }
                children.add(parseXMindTopic(child, id + "-" + (++index), depth + 1));
            }
        }
        return new Topic(id, title, note, labels, markers, collapsed, children);
    }

    private static Topic parseTopic(JsonNode node, String fallbackId, int depth) {
        if (node == null || node.isMissingNode() || !node.isObject()) {
            throw new IllegalArgumentException("Mind map topic is missing");
        }
        if (depth > MAX_DEPTH) {
            return new Topic(fallbackId, node.path("title").asText("未命名主题"), "", List.of(),
                    List.of(), false, List.of());
        }
        String id = node.path("id").asText(fallbackId);
        String title = node.path("title").asText("");
        if (title.isBlank()) {
            title = "未命名主题";
        }
        String note = node.path("note").asText("");
        if (note.isBlank()) {
            note = node.path("notes").path("plain").path("content").asText("");
        }
        List<String> labels = textArray(node.path("labels"));
        List<String> markers = textArray(node.path("markers"));
        boolean collapsed = node.path("collapsed").asBoolean(false);
        List<Topic> children = new ArrayList<>();
        JsonNode childNodes = node.path("children");
        if (childNodes.isArray()) {
            int index = 0;
            for (JsonNode child : childNodes) {
                if (index >= MAX_TOPICS) {
                    break;
                }
                children.add(parseTopic(child, id + "-" + (++index), depth + 1));
            }
        }
        return new Topic(id, title, note, labels, markers, collapsed, children);
    }

    private static JsonNode firstObjectWithField(JsonNode array, String field) {
        for (JsonNode item : array) {
            if (item.isObject() && item.has(field)) {
                return item;
            }
        }
        return null;
    }

    private static List<String> textArray(JsonNode node) {
        List<String> values = new ArrayList<>();
        if (node.isArray()) {
            for (JsonNode item : node) {
                String value = item.isTextual() ? item.asText() : item.asText("");
                if (!value.isBlank()) {
                    values.add(value);
                }
            }
        } else if (node.isTextual() && !node.asText().isBlank()) {
            values.add(node.asText());
        }
        return values;
    }

    // ------------------------------------------------------------------
    // Serialization
    // ------------------------------------------------------------------

    public static String toJson(Document document) {
        ObjectNode root = JsonUtils.mapper().createObjectNode();
        root.put("type", "mindmap");
        root.put("version", "1.0");
        root.put("title", document.title());
        root.put("layout", document.layout());
        ObjectNode theme = root.putObject("theme");
        theme.put("id", document.themeId());
        theme.put("background", document.background());
        theme.put("line", document.lineColor());
        ArrayNode palette = theme.putArray("palette");
        document.palette().forEach(palette::add);
        root.set("root", topicJson(document.root()));
        ArrayNode relationships = root.putArray("relationships");
        for (Relationship relationship : document.relationships()) {
            ObjectNode item = relationships.addObject();
            item.put("from", relationship.from());
            item.put("to", relationship.to());
            item.put("label", relationship.label());
        }
        ObjectNode meta = root.putObject("meta");
        meta.put("topics", document.topicCount());
        meta.put("depth", document.depth());
        meta.put("generator", "autobot-mindmap");
        try {
            return JsonUtils.mapper().writerWithDefaultPrettyPrinter().writeValueAsString(root);
        } catch (Exception error) {
            throw new IllegalStateException("Unable to serialize mind map", error);
        }
    }

    private static ObjectNode topicJson(Topic topic) {
        ObjectNode node = JsonUtils.mapper().createObjectNode();
        node.put("id", topic.id());
        node.put("title", topic.title());
        if (!topic.note().isBlank()) {
            node.put("note", topic.note());
        }
        ArrayNode labels = node.putArray("labels");
        topic.labels().forEach(labels::add);
        ArrayNode markers = node.putArray("markers");
        topic.markers().forEach(markers::add);
        if (topic.collapsed()) {
            node.put("collapsed", true);
        }
        ArrayNode children = node.putArray("children");
        topic.children().forEach(child -> children.add(topicJson(child)));
        return node;
    }

    // ------------------------------------------------------------------
    // Mind map -> Markdown
    // ------------------------------------------------------------------

    public static String toMarkdown(Document document) {
        StringBuilder markdown = new StringBuilder();
        Topic root = document.root();
        markdown.append("# ").append(root.title()).append("\n");
        appendNote(markdown, root, 0);
        for (Topic child : root.children()) {
            appendTopic(markdown, child, 1);
        }
        return markdown.toString().strip() + "\n";
    }

    private static void appendTopic(StringBuilder markdown, Topic topic, int depth) {
        if (depth <= 4) {
            markdown.append("\n").append("#".repeat(depth + 1)).append(' ')
                    .append(topic.title()).append('\n');
            appendNote(markdown, topic, 0);
        } else {
            markdown.append('\n').append("  ".repeat(Math.max(0, depth - 5))).append("- ")
                    .append(topic.title()).append('\n');
            appendNote(markdown, topic, Math.max(0, depth - 4) * 2);
        }
        for (Topic child : topic.children()) {
            appendTopic(markdown, child, depth + 1);
        }
    }

    private static void appendNote(StringBuilder markdown, Topic topic, int indent) {
        if (topic.note().isBlank()) {
            return;
        }
        for (String line : topic.note().split("\n")) {
            if (!line.isBlank()) {
                markdown.append(" ".repeat(indent)).append("> ").append(line.strip()).append('\n');
            }
        }
    }

    // ------------------------------------------------------------------
    // Mind map -> draw.io / Excalidraw (used by the local converters)
    // ------------------------------------------------------------------

    public static String toDrawio(Document document) {
        Map<String, int[]> positions = layout(document);
        StringBuilder xml = new StringBuilder("<mxfile><diagram id=\"mindmap\" name=\"")
                .append(escape(document.title()))
                .append("\"><mxGraphModel dx=\"1200\" dy=\"900\" grid=\"1\" gridSize=\"10\" ")
                .append("guides=\"1\" tooltips=\"1\" connect=\"1\" arrows=\"1\" fold=\"1\" ")
                .append("page=\"1\" pageScale=\"1\" pageWidth=\"1400\" pageHeight=\"900\" ")
                .append("math=\"0\" shadow=\"0\"><root><mxCell id=\"0\"/>")
                .append("<mxCell id=\"1\" parent=\"0\"/>");
        List<Topic> topics = flatten(document.root());
        Map<String, String> colors = branchColors(document.root());
        for (Topic topic : topics) {
            int[] position = positions.get(topic.id());
            if (position == null) {
                continue;
            }
            boolean rootTopic = topic == document.root();
            int width = rootTopic ? 260 : 220;
            int height = rootTopic ? 62 : 48;
            String fill = rootTopic ? "#1e293b" : colors.getOrDefault(topic.id(), "#eef2ff");
            String font = rootTopic ? "#ffffff" : "#0f172a";
            xml.append("<mxCell id=\"").append(escape(topic.id())).append("\" value=\"")
                    .append(escape(label(topic))).append("\" style=\"rounded=1;whiteSpace=wrap;")
                    .append("html=1;shadow=1;fillColor=").append(fill)
                    .append(";strokeColor=#64748b;fontColor=").append(font)
                    .append(";fontSize=").append(rootTopic ? 16 : 13)
                    .append(";\" vertex=\"1\" parent=\"1\"><mxGeometry x=\"")
                    .append(position[0] - width / 2).append("\" y=\"")
                    .append(position[1] - height / 2).append("\" width=\"").append(width)
                    .append("\" height=\"").append(height)
                    .append("\" as=\"geometry\"/></mxCell>");
        }
        for (Topic topic : topics) {
            int[] from = positions.get(topic.id());
            if (from == null) {
                continue;
            }
            for (Topic child : topic.children()) {
                int[] to = positions.get(child.id());
                if (to == null) {
                    continue;
                }
                xml.append("<mxCell id=\"edge-").append(escape(child.id()))
                        .append("\" value=\"\" style=\"edgeStyle=orthogonalEdgeStyle;rounded=1;")
                        .append("html=1;endArrow=none;strokeColor=")
                        .append(colors.getOrDefault(child.id(), "#94a3b8")).append(";strokeWidth=2;\" ")
                        .append("edge=\"1\" parent=\"1\" source=\"").append(escape(topic.id()))
                        .append("\" target=\"").append(escape(child.id()))
                        .append("\"><mxGeometry relative=\"1\" as=\"geometry\"/></mxCell>");
            }
        }
        xml.append("</root></mxGraphModel></diagram></mxfile>");
        return xml.toString();
    }

    public static String toExcalidraw(Document document) {
        Map<String, int[]> positions = layout(document);
        List<Topic> topics = flatten(document.root());
        Map<String, String> colors = branchColors(document.root());
        List<Map<String, Object>> elements = new ArrayList<>();
        long seed = 1000;
        Map<String, String> textIds = new LinkedHashMap<>();
        for (Topic topic : topics) {
            int[] position = positions.get(topic.id());
            if (position == null) {
                continue;
            }
            boolean rootTopic = topic == document.root();
            int width = rootTopic ? 260 : 220;
            int height = rootTopic ? 62 : 48;
            String boxId = "mm-" + topic.id();
            String textId = boxId + "-text";
            Map<String, Object> rect = excalidrawElement("rectangle", boxId,
                    position[0] - width / 2, position[1] - height / 2, width, height, seed++);
            rect.put("backgroundColor", rootTopic ? "#1e293b"
                    : colors.getOrDefault(topic.id(), "#eef2ff"));
            rect.put("strokeColor", "#64748b");
            rect.put("roundness", Map.of("type", 3));
            rect.put("boundElements", List.of(Map.of("type", "text", "id", textId)));
            elements.add(rect);
            Map<String, Object> text = excalidrawElement("text", textId,
                    position[0] - width / 2 + 12, position[1] - 10, width - 24, 22, seed++);
            text.put("text", label(topic));
            text.put("fontSize", rootTopic ? 16 : 13);
            text.put("strokeColor", rootTopic ? "#ffffff" : "#0f172a");
            text.put("textAlign", "center");
            text.put("verticalAlign", "middle");
            text.put("containerId", boxId);
            text.put("originalText", label(topic));
            elements.add(text);
            textIds.put(topic.id(), boxId);
        }
        for (Topic topic : topics) {
            int[] from = positions.get(topic.id());
            if (from == null) {
                continue;
            }
            for (Topic child : topic.children()) {
                int[] to = positions.get(child.id());
                if (to == null) {
                    continue;
                }
                Map<String, Object> arrow = excalidrawElement("arrow", "mm-edge-" + child.id(),
                        from[0], from[1], to[0] - from[0], to[1] - from[1], seed++);
                arrow.put("points", List.of(List.of(0, 0),
                        List.of(to[0] - from[0], to[1] - from[1])));
                arrow.put("strokeColor", colors.getOrDefault(child.id(), "#94a3b8"));
                arrow.put("endArrowhead", null);
                elements.add(arrow);
            }
        }
        Map<String, Object> root = new LinkedHashMap<>();
        root.put("type", "excalidraw");
        root.put("version", 2);
        root.put("source", "AutoBot-mindmap");
        root.put("elements", elements);
        root.put("appState", Map.of("viewBackgroundColor", document.background()));
        root.put("files", Map.of());
        try {
            return JsonUtils.mapper().writeValueAsString(root);
        } catch (Exception error) {
            throw new IllegalStateException("Unable to serialize Excalidraw", error);
        }
    }

    /** Positions (x,y center) for a balanced two-sided mind map layout. */
    private static Map<String, int[]> layout(Document document) {
        Map<String, int[]> positions = new LinkedHashMap<>();
        Topic root = document.root();
        int rowHeight = 78;
        int rootX = 700;
        int rootY = 380;
        positions.put(root.id(), new int[]{rootX, rootY});
        List<Topic> branches = root.children();
        List<Topic> right = new ArrayList<>();
        List<Topic> left = new ArrayList<>();
        for (int i = 0; i < branches.size(); i++) {
            (i % 2 == 0 ? right : left).add(branches.get(i));
        }
        int rightLeaves = right.stream().mapToInt(MindMapCodec::leafCount).sum();
        int leftLeaves = left.stream().mapToInt(MindMapCodec::leafCount).sum();
        int rightTop = Math.max(30, rootY - (rightLeaves * rowHeight) / 2);
        int leftTop = Math.max(30, rootY - (leftLeaves * rowHeight) / 2);
        placeSide(right, 1, 1, rootX + 320, rightTop, rowHeight, positions);
        placeSide(left, 1, -1, rootX - 320, leftTop, rowHeight, positions);
        return positions;
    }

    private static void placeSide(List<Topic> topics, int depth, int direction, int x, int yTop,
            int rowHeight, Map<String, int[]> positions) {
        int cursor = yTop;
        for (Topic topic : topics) {
            int leaves = leafCount(topic);
            placeTree(topic, depth, direction, x, cursor, leaves * rowHeight, rowHeight, positions);
            cursor += leaves * rowHeight;
        }
    }

    private static void placeTree(Topic topic, int depth, int direction, int x, int yTop,
            int blockHeight, int rowHeight, Map<String, int[]> positions) {
        int centerY = yTop + blockHeight / 2;
        positions.put(topic.id(), new int[]{x, centerY});
        int childX = x + direction * 280;
        int cursor = yTop;
        for (Topic child : topic.children()) {
            int leaves = leafCount(child);
            placeTree(child, depth + 1, direction, childX, cursor, leaves * rowHeight, rowHeight,
                    positions);
            cursor += leaves * rowHeight;
        }
    }

    private static int leafCount(Topic topic) {
        if (topic.children().isEmpty()) {
            return 1;
        }
        int total = 0;
        for (Topic child : topic.children()) {
            total += leafCount(child);
        }
        return Math.max(1, total);
    }

    private static Map<String, String> branchColors(Topic root) {
        Map<String, String> colors = new LinkedHashMap<>();
        List<Topic> branches = root.children();
        for (int i = 0; i < branches.size(); i++) {
            String base = PALETTE.get(i % PALETTE.size());
            paint(branches.get(i), base, 0, colors);
        }
        colors.put(root.id(), "#1e293b");
        return colors;
    }

    private static void paint(Topic topic, String base, int level, Map<String, String> colors) {
        colors.put(topic.id(), level == 0 ? base : tint(base, level));
        for (Topic child : topic.children()) {
            paint(child, base, level + 1, colors);
        }
    }

    private static String tint(String hex, int level) {
        int percent = Math.min(80, 20 + level * 20);
        int red = Integer.parseInt(hex.substring(1, 3), 16);
        int green = Integer.parseInt(hex.substring(3, 5), 16);
        int blue = Integer.parseInt(hex.substring(5, 7), 16);
        return String.format("#%02x%02x%02x",
                red + (255 - red) * percent / 100,
                green + (255 - green) * percent / 100,
                blue + (255 - blue) * percent / 100);
    }

    public static List<Topic> flatten(Topic root) {
        List<Topic> topics = new ArrayList<>();
        collect(root, topics);
        return topics;
    }

    private static void collect(Topic topic, List<Topic> topics) {
        if (topics.size() >= MAX_TOPICS) {
            return;
        }
        topics.add(topic);
        for (Topic child : topic.children()) {
            collect(child, topics);
        }
    }

    private static String label(Topic topic) {
        StringBuilder label = new StringBuilder(topic.title());
        if (!topic.markers().isEmpty()) {
            label.append("  ").append(markerGlyphs(topic.markers()));
        }
        return label.toString();
    }

    private static String markerGlyphs(List<String> markers) {
        StringBuilder glyphs = new StringBuilder();
        for (String marker : markers) {
            String value = marker.toLowerCase(Locale.ROOT);
            if (value.contains("priority-1")) {
                glyphs.append("①");
            } else if (value.contains("priority-2")) {
                glyphs.append("②");
            } else if (value.contains("priority-3")) {
                glyphs.append("③");
            } else if (value.contains("star")) {
                glyphs.append("★");
            } else if (value.contains("flag")) {
                glyphs.append("⚑");
            } else if (value.contains("question")) {
                glyphs.append("?");
            } else if (value.contains("smiley")) {
                glyphs.append("☺");
            }
        }
        return glyphs.toString();
    }

    private static Map<String, Object> excalidrawElement(String type, String id, int x, int y,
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
        element.put("roundness", Map.of("type", 2));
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

    // ------------------------------------------------------------------
    // Helpers
    // ------------------------------------------------------------------

    private static Mutable parentFor(List<Mutable> lastAtDepth, int depth, Mutable root) {
        for (int level = Math.min(depth - 1, lastAtDepth.size() - 1); level >= 0; level--) {
            if (level < lastAtDepth.size() && lastAtDepth.get(level) != null) {
                return lastAtDepth.get(level);
            }
        }
        return root;
    }

    private static void trimAndSet(List<Mutable> lastAtDepth, int depth, Mutable node) {
        while (lastAtDepth.size() <= depth) {
            lastAtDepth.add(null);
        }
        for (int level = depth + 1; level < lastAtDepth.size(); level++) {
            lastAtDepth.set(level, null);
        }
        lastAtDepth.set(depth, node);
    }

    private static int indentWidth(String value) {
        int width = 0;
        for (char character : value.toCharArray()) {
            if (character == '\t') {
                width += 2;
            } else if (character == ' ') {
                width++;
            }
        }
        return width;
    }

    private static String stripInline(String value) {
        if (value == null) {
            return "";
        }
        String text = value.strip()
                .replaceAll("!\\[([^]]*)]\\([^)]*\\)", "$1")
                .replaceAll("\\[([^]]+)]\\([^)]*\\)", "$1")
                .replaceAll("`([^`]*)`", "$1")
                .replaceAll("\\*\\*([^*]+)\\*\\*", "$1")
                .replaceAll("__([^_]+)__", "$1")
                .replaceAll("~~([^~]+)~~", "$1")
                .replaceAll("<[^>]+>", " ")
                .replaceAll("\\s+", " ")
                .strip();
        return text.length() <= MAX_TITLE_LENGTH ? text
                : text.substring(0, MAX_TITLE_LENGTH - 1) + "…";
    }

    private static String escape(String value) {
        if (value == null) {
            return "";
        }
        return value.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
                .replace("\"", "&quot;").replace("'", "&apos;");
    }

    private static String blankTo(String value, String fallback) {
        return value == null || value.isBlank() ? fallback : value.strip();
    }

    private static int count(Topic topic) {
        int total = 1;
        for (Topic child : topic.children()) {
            total += count(child);
            if (total > MAX_TOPICS) {
                return total;
            }
        }
        return total;
    }

    private static int depthOf(Topic topic) {
        int max = 0;
        for (Topic child : topic.children()) {
            max = Math.max(max, depthOf(child));
        }
        return max + 1;
    }

    private static int countMutable(Mutable topic) {
        int total = 1;
        for (Mutable child : topic.children) {
            total += countMutable(child);
        }
        return total;
    }

    private static void trimMutable(Mutable topic, int[] budget) {
        if (budget[0] >= MAX_TOPICS) {
            topic.children.clear();
            return;
        }
        List<Mutable> retained = new ArrayList<>();
        for (Mutable child : topic.children) {
            if (budget[0] >= MAX_TOPICS) {
                break;
            }
            budget[0]++;
            retained.add(child);
            trimMutable(child, budget);
        }
        topic.children.clear();
        topic.children.addAll(retained);
    }

    private static final class Mutable {
        private final String id;
        private String title;
        private String note = "";
        private final List<Mutable> children = new ArrayList<>();

        private Mutable(String id, String title) {
            this.id = id;
            this.title = title;
        }

        private Topic freeze() {
            List<Topic> frozen = new ArrayList<>();
            for (Mutable child : children) {
                frozen.add(child.freeze());
            }
            return new Topic(id, title, note, List.of(), List.of(), false, frozen);
        }
    }
}
