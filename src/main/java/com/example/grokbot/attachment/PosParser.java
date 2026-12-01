package com.example.grokbot.attachment;

import com.example.grokbot.common.util.JsonUtils;
import com.example.grokbot.common.util.Texts;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.springframework.stereotype.Component;

/**
 * Parser/renderer for the JSON ".pos" diagram format. It recognises two common document shapes:
 * UML sequence diagrams ({@code diagram.elements.elements} with life lines + linkers) and
 * hierarchical mind maps ({@code diagram.elements.children}). Both are converted to a human-readable
 * outline for AI context and to the best matching deliverable format (draw.io for sequence diagrams,
 * Markdown for mind maps) without any external editor.
 */
@Component
public class PosParser {

    public record PosDocument(String type, String title, String text, String suggestedFormat,
            Map<String, Object> metadata, List<Actor> actors, List<Message> messages,
            List<MindNode> outline) {
    }

    public record Actor(String label, double x) {
    }

    public record Message(double y, String from, String to, String text, boolean self) {
    }

    public record MindNode(String title, int depth) {
    }

    public PosDocument parse(String filename, byte[] bytes) {
        try {
            var root = JsonUtils.read(new String(bytes, StandardCharsets.UTF_8));
            var diagram = root.path("diagram").path("elements");
            var inner = diagram.path("elements");
            if (inner.isObject() && inner.size() > 0) {
                return parseSequence(filename, diagram, inner);
            }
            var children = diagram.path("children");
            if (children.isArray() && children.size() > 0) {
                return parseMindMap(filename, diagram);
            }
            String title = diagram.path("title").asText(defaultTitle(filename));
            return new PosDocument("unknown", title, "# " + title + "\n\n（POS 文件未识别到可解析的图形结构）",
                    "markdown", Map.of("posType", "unknown"), List.of(), List.of(), List.of());
        } catch (RuntimeException error) {
            String title = defaultTitle(filename);
            return new PosDocument("unknown", title,
                    "# " + title + "\n\n（POS JSON 解析失败：" + error.getMessage() + "）",
                    "markdown", Map.of("posType", "unknown", "parseError", String.valueOf(error.getMessage())),
                    List.of(), List.of(), List.of());
        }
    }

    private PosDocument parseSequence(String filename, com.fasterxml.jackson.databind.JsonNode diagram,
            com.fasterxml.jackson.databind.JsonNode inner) {
        String title = defaultTitle(filename);
        List<Actor> actors = new ArrayList<>();
        List<com.fasterxml.jackson.databind.JsonNode> messages = new ArrayList<>();
        for (var entry : inner.properties()) {
            var element = entry.getValue();
            String name = element.path("name").asText("");
            var props = element.path("props");
            String text = textOf(element);
            if (name.contains("life_line") || name.contains("lifeline")) {
                String label = text;
                if (Texts.isBlank(label) && !Texts.isBlank(element.path("title").asText(""))
                        && !"生命线".equals(element.path("title").asText())
                        && !"角色生命线".equals(element.path("title").asText())) {
                    label = element.path("title").asText();
                }
                double x = props.path("x").asDouble(0);
                if (Texts.isBlank(label)) {
                    label = "角色";
                }
                actors.add(new Actor(label.strip(), x));
            } else if ("text".equals(name) && !text.isBlank()) {
                title = text.strip();
            } else if ("linker".equals(name) && !text.isBlank()) {
                messages.add(element);
            }
        }
        actors.sort(Comparator.comparingDouble(Actor::x));
        if (actors.isEmpty()) {
            actors.add(new Actor("Actor", 280));
        }
        List<Message> ordered = new ArrayList<>();
        for (var element : messages) {
            var from = element.path("from");
            var to = element.path("to");
            double y = element.path("points").path(0).path("y").asDouble(
                    Math.max(from.path("y").asDouble(0), to.path("y").asDouble(0)));
            String fromLabel = nearestActor(actors, from.path("x").asDouble(0));
            String toLabel = nearestActor(actors, to.path("x").asDouble(0));
            ordered.add(new Message(y, fromLabel, toLabel, textOf(element).replace('\n', ' ').strip(),
                    fromLabel.equals(toLabel)));
        }
        ordered.sort(Comparator.comparingDouble(Message::y));
        StringBuilder text = new StringBuilder();
        text.append("# ").append(title).append("\n\n## 参与者\n");
        for (Actor actor : actors) {
            text.append("- ").append(actor.label()).append('\n');
        }
        text.append("\n## 消息时序\n");
        for (int i = 0; i < ordered.size(); i++) {
            Message message = ordered.get(i);
            text.append(i + 1).append(". ").append(message.from());
            if (message.self()) {
                text.append(" 内部：");
            } else {
                text.append(" → ").append(message.to()).append("：");
            }
            text.append(message.text()).append('\n');
        }
        Map<String, Object> metadata = new LinkedHashMap<>();
        metadata.put("posType", "sequence");
        metadata.put("suggestedFormat", "drawio");
        metadata.put("actorCount", actors.size());
        metadata.put("messageCount", ordered.size());
        return new PosDocument("sequence", title, text.toString(), "drawio", metadata,
                List.copyOf(actors), List.copyOf(ordered), List.of());
    }

    private PosDocument parseMindMap(String filename, com.fasterxml.jackson.databind.JsonNode diagram) {
        String title = diagram.path("title").asText(defaultTitle(filename));
        List<MindNode> outline = new ArrayList<>();
        flatten(diagram.path("children"), 1, outline);
        StringBuilder text = new StringBuilder("# ").append(title).append("\n\n");
        for (MindNode node : outline) {
            int level = Math.min(6, node.depth() + 1);
            text.append("#".repeat(level)).append(' ').append(node.title()).append('\n');
        }
        Map<String, Object> metadata = new LinkedHashMap<>();
        metadata.put("posType", "mindmap");
        metadata.put("suggestedFormat", "markdown");
        metadata.put("nodeCount", outline.size());
        return new PosDocument("mindmap", title, text.toString(), "markdown", metadata,
                List.of(), List.of(), List.copyOf(outline));
    }

    private void flatten(com.fasterxml.jackson.databind.JsonNode children, int depth, List<MindNode> out) {
        if (children == null || !children.isArray()) {
            return;
        }
        for (var child : children) {
            String title = child.path("title").asText("");
            if (!title.isBlank()) {
                out.add(new MindNode(title.strip(), depth));
            }
            flatten(child.path("children"), depth + 1, out);
        }
    }

    /** Render a POS document as a valid deliverable payload for the requested format. */
    public String render(PosDocument document, String format) {
        String target = format == null ? document.suggestedFormat() : format;
        if ("drawio".equals(target) && "sequence".equals(document.type())) {
            return drawioSequence(document);
        }
        if ("html".equals(target)) {
            String body = document.text().replace("&", "&amp;").replace("<", "&lt;")
                    .replace(">", "&gt;");
            return "<!DOCTYPE html><html><head><meta charset=\"utf-8\"><title>"
                    + escape(document.title()) + "</title></head><body><pre style=\"white-space:pre-wrap;font-family:system-ui,sans-serif;max-width:960px;margin:40px auto;line-height:1.7\">"
                    + body + "</pre></body></html>";
        }
        return document.text();
    }

    private String drawioSequence(PosDocument document) {
        int height = 220 + document.messages().size() * 60;
        StringBuilder xml = new StringBuilder();
        xml.append("<mxfile><diagram id=\"autobot-pos-sequence\" name=\"")
                .append(escape(document.title())).append("\"><mxGraphModel dx=\"900\" dy=\"600\" grid=\"1\" gridSize=\"10\" guides=\"1\" tooltips=\"1\" connect=\"1\" arrows=\"1\" fold=\"1\" page=\"1\" pageScale=\"1\" pageWidth=\"1000\" pageHeight=\"")
                .append(height).append("\" math=\"0\" shadow=\"0\"><root><mxCell id=\"0\"/><mxCell id=\"1\" parent=\"0\"/>");
        java.util.Map<String, Integer> centers = new java.util.LinkedHashMap<>();
        int index = 0;
        for (Actor actor : document.actors()) {
            int x = 40 + index * 220;
            centers.put(actor.label(), x + 80);
            xml.append("<mxCell id=\"actor-").append(index).append("\" value=\"")
                    .append(escape(actor.label()))
                    .append("\" style=\"rounded=0;whiteSpace=wrap;html=1;fillColor=#eef2ff;strokeColor=#64748b;\" vertex=\"1\" parent=\"1\">")
                    .append("<mxGeometry x=\"").append(x).append("\" y=\"20\" width=\"160\" height=\"40\" as=\"geometry\"/></mxCell>");
            xml.append("<mxCell id=\"life-").append(index)
                    .append("\" value=\"\" style=\"endArrow=none;dashed=1;strokeColor=#94a3b8;html=1;\" edge=\"1\" parent=\"1\">")
                    .append("<mxGeometry relative=\"1\" as=\"geometry\"><mxPoint x=\"").append(x + 80)
                    .append("\" y=\"60\" as=\"sourcePoint\"/><mxPoint x=\"").append(x + 80)
                    .append("\" y=\"").append(height - 40).append("\" as=\"targetPoint\"/></mxGeometry></mxCell>");
            index++;
        }
        int row = 0;
        for (Message message : document.messages()) {
            int y = 120 + row * 60;
            int sx = centers.getOrDefault(message.from(), centers.values().stream().findFirst().orElse(120));
            int tx = centers.getOrDefault(message.to(), sx);
            boolean self = Math.abs(sx - tx) < 2;
            xml.append("<mxCell id=\"msg-").append(row).append("\" value=\"")
                    .append(escape(message.text()))
                    .append("\" style=\"endArrow=classic;html=1;rounded=0;strokeColor=#334155;html=1;\" edge=\"1\" parent=\"1\">")
                    .append("<mxGeometry relative=\"1\" as=\"geometry\"><mxPoint x=\"").append(sx)
                    .append("\" y=\"").append(y).append("\" as=\"sourcePoint\"/><mxPoint x=\"")
                    .append(self ? sx + 40 : tx).append("\" y=\"").append(self ? y + 30 : y)
                    .append("\" as=\"targetPoint\"/></mxGeometry></mxCell>");
            row++;
        }
        xml.append("</root></mxGraphModel></diagram></mxfile>");
        return xml.toString();
    }

    private String textOf(com.fasterxml.jackson.databind.JsonNode element) {
        String direct = element.path("text").asText("");
        if (!direct.isBlank()) {
            return direct;
        }
        var blocks = element.path("textBlock");
        if (blocks.isArray()) {
            StringBuilder text = new StringBuilder();
            for (var block : blocks) {
                String value = block.path("text").asText("");
                if (!value.isBlank()) {
                    if (!text.isEmpty()) {
                        text.append('\n');
                    }
                    text.append(value);
                }
            }
            return text.toString();
        }
        return "";
    }

    private String nearestActor(List<Actor> actors, double x) {
        return actors.stream().min(Comparator.comparingDouble(actor -> Math.abs(actor.x() - x)))
                .map(Actor::label).orElse(actors.get(0).label());
    }

    private String defaultTitle(String filename) {
        if (Texts.isBlank(filename)) {
            return "POS 图示";
        }
        String value = filename;
        int slash = Math.max(value.lastIndexOf('/'), value.lastIndexOf('\\'));
        if (slash >= 0) {
            value = value.substring(slash + 1);
        }
        return value.replaceAll("(?i)\\.pos$", "");
    }

    private String escape(String value) {
        return value == null ? "" : value.replace("&", "&amp;").replace("<", "&lt;")
                .replace(">", "&gt;").replace("\"", "&quot;").replace("'", "&apos;");
    }
}
