package com.example.grokbot.deliverable.architecture;

import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/** Exports the canonical architecture model to an editable draw.io mxfile. */
public final class ArchitectureDrawioExporter {

    private ArchitectureDrawioExporter() {
    }

    public static String render(ArchitectureDocument document) {
        ArchitectureLayout.Layout layout = ArchitectureLayout.compute(document);
        ArchitectureTheme theme = ArchitectureTheme.of(document.style().theme());
        Map<String, ArchitectureLayout.GroupBox> groups = new LinkedHashMap<>();
        for (ArchitectureLayout.GroupBox group : layout.groups()) {
            groups.put(group.id(), group);
        }
        Map<String, ArchitectureLayout.NodeBox> nodes = new LinkedHashMap<>();
        for (ArchitectureLayout.NodeBox node : layout.nodes()) {
            nodes.put(node.node().id(), node);
        }
        StringBuilder xml = new StringBuilder();
        xml.append("<mxfile host=\"app.diagrams.net\" agent=\"AutoBot\" version=\"24.7.17\" ")
                .append("type=\"device\"><diagram id=\"architecture\" name=\"")
                .append(escape(document.title())).append("\">")
                .append("<mxGraphModel dx=\"1400\" dy=\"900\" grid=\"1\" gridSize=\"10\" ")
                .append("guides=\"1\" tooltips=\"1\" connect=\"1\" arrows=\"1\" fold=\"1\" ")
                .append("page=\"1\" pageScale=\"1\" pageWidth=\"").append((int) layout.width() + 80)
                .append("\" pageHeight=\"").append((int) layout.height() + 80)
                .append("\" math=\"0\" shadow=\"0\"><root><mxCell id=\"0\"/>")
                .append("<mxCell id=\"1\" parent=\"0\"/>");
        for (ArchitectureLayout.GroupBox group : layout.groups()) {
            xml.append("<mxCell id=\"g-").append(escape(group.id())).append("\" value=\"")
                    .append(escape(group.title()))
                    .append("\" style=\"swimlane;html=1;startSize=34;horizontal=1;rounded=1;")
                    .append("dashed=1;dashPattern=6 4;fillColor=")
                    .append(ArchitectureTheme.hex(theme.groupFill())).append(";strokeColor=")
                    .append(ArchitectureTheme.hex(theme.groupStroke()))
                    .append(";fontColor=").append(ArchitectureTheme.hex(theme.ink()))
                    .append(";fontSize=13;fontStyle=1;verticalAlign=top;container=1;collapsible=0;")
                    .append("\" vertex=\"1\" parent=\"1\"><mxGeometry x=\"")
                    .append(number(group.x())).append("\" y=\"").append(number(group.y()))
                    .append("\" width=\"").append(number(group.width())).append("\" height=\"")
                    .append(number(group.height()))
                    .append("\" as=\"geometry\"/></mxCell>");
        }
        for (ArchitectureLayout.NodeBox box : layout.nodes()) {
            ArchitectureDocument.Node node = box.node();
            boolean grouped = box.group() != null && groups.containsKey(box.group().id());
            String parent = grouped ? "g-" + box.group().id() : "1";
            double x = grouped ? box.x() - groups.get(box.group().id()).x() : box.x();
            double y = grouped ? box.y() - groups.get(box.group().id()).y() : box.y();
            String color = ArchitectureTheme.hex(theme.kind(node.kind()));
            String fill = ArchitectureTheme.hex(theme.tint(node.kind(), 0.94));
            xml.append("<mxCell id=\"n-").append(escape(node.id())).append("\" value=\"")
                    .append(nodeValue(node, theme)).append("\" style=\"rounded=1;whiteSpace=wrap;")
                    .append("html=1;align=left;verticalAlign=middle;spacingLeft=14;spacingRight=10;")
                    .append("fillColor=").append(fill).append(";strokeColor=").append(color)
                    .append(";strokeWidth=1.4;fontColor=")
                    .append(ArchitectureTheme.hex(theme.ink()))
                    .append(";fontSize=12;fontStyle=1;arcSize=10;\" vertex=\"1\" parent=\"")
                    .append(parent).append("\"><mxGeometry x=\"").append(number(x))
                    .append("\" y=\"").append(number(y)).append("\" width=\"")
                    .append(number(box.width())).append("\" height=\"").append(number(box.height()))
                    .append("\" as=\"geometry\"/></mxCell>");
        }
        for (ArchitectureLayout.EdgePath edge : layout.edges()) {
            ArchitectureDocument.Edge value = edge.edge();
            String color = ArchitectureTheme.hex(theme.kind(value.kind()));
            boolean dashed = "async".equalsIgnoreCase(value.kind())
                    || "event".equalsIgnoreCase(value.kind());
            String label = !value.label().isBlank() ? value.label() : value.protocol();
            xml.append("<mxCell id=\"e-").append(escape(value.id())).append("\" value=\"")
                    .append(escape(label))
                    .append("\" style=\"edgeStyle=orthogonalEdgeStyle;rounded=1;html=1;")
                    .append("endArrow=block;endFill=1;strokeColor=").append(color)
                    .append(";strokeWidth=1.5;fontSize=10;labelBackgroundColor=")
                    .append(ArchitectureTheme.hex(theme.surface())).append(";")
                    .append(dashed ? "dashed=1;dashPattern=6 4;" : "")
                    .append("\" edge=\"1\" parent=\"1\" source=\"n-")
                    .append(escape(value.from())).append("\" target=\"n-")
                    .append(escape(value.to()))
                    .append("\"><mxGeometry relative=\"1\" as=\"geometry\"/></mxCell>");
        }
        if (document.style().showLegend() && !layout.usedKinds().isEmpty()) {
            legend(xml, layout, theme);
        }
        xml.append("<mxCell id=\"footer\" value=\"AutoBot Architecture\" style=\"text;html=1;")
                .append("strokeColor=none;fillColor=none;fontColor=")
                .append(ArchitectureTheme.hex(theme.muted()))
                .append(";fontSize=9;align=right;\" vertex=\"1\" parent=\"1\"><mxGeometry x=\"")
                .append(number(layout.width() - 190)).append("\" y=\"")
                .append(number(layout.height() - 24)).append("\" width=\"150\" height=\"18\" ")
                .append("as=\"geometry\"/></mxCell>");
        xml.append("</root></mxGraphModel></diagram></mxfile>");
        return xml.toString();
    }

    private static String nodeValue(ArchitectureDocument.Node node, ArchitectureTheme theme) {
        StringBuilder value = new StringBuilder("<b>").append(escape(node.title())).append("</b>");
        String sub = !node.subtitle().isBlank() ? node.subtitle() : node.tech();
        if (!sub.isBlank()) {
            value.append("<br><font style='font-size:10px;color:")
                    .append(ArchitectureTheme.hex(theme.muted())).append("'>")
                    .append(escape(sub)).append("</font>");
        }
        if (!node.tech().isBlank() && !node.tech().equals(sub)) {
            value.append("<br><font style='font-size:9px;color:")
                    .append(ArchitectureTheme.hex(theme.muted())).append("'>")
                    .append(escape(node.tech())).append("</font>");
        }
        // The XML attribute stores HTML, so the structural tags are escaped for XML while the
        // text inside them was already HTML-escaped above.
        return value.toString().replace("<", "&lt;").replace(">", "&gt;");
    }

    private static void legend(StringBuilder xml, ArchitectureLayout.Layout layout,
            ArchitectureTheme theme) {
        double x = 40;
        double y = layout.height() - 86;
        double width = Math.min(760, layout.width() - 80);
        xml.append("<mxCell id=\"legend\" value=\"图例\" style=\"rounded=1;whiteSpace=wrap;")
                .append("html=1;align=left;verticalAlign=top;spacingLeft=12;fillColor=")
                .append(ArchitectureTheme.hex(theme.surface())).append(";strokeColor=")
                .append(ArchitectureTheme.hex(theme.line()))
                .append(";fontColor=").append(ArchitectureTheme.hex(theme.ink()))
                .append(";fontSize=10;fontStyle=1;\" vertex=\"1\" parent=\"1\"><mxGeometry x=\"")
                .append(number(x)).append("\" y=\"").append(number(y)).append("\" width=\"")
                .append(number(width)).append("\" height=\"56\" as=\"geometry\"/></mxCell>");
        int index = 0;
        for (String kind : layout.usedKinds()) {
            double cellX = x + 14 + (index % 6) * 112;
            double cellY = y + 10 + (index / 6) * 20;
            xml.append("<mxCell id=\"legend-").append(index).append("\" value=\"")
                    .append(escape(ArchitectureSvgRenderer.kindLabel(kind)))
                    .append("\" style=\"rounded=1;whiteSpace=wrap;html=1;align=left;")
                    .append("verticalAlign=middle;spacingLeft=8;fillColor=")
                    .append(ArchitectureTheme.hex(theme.kind(kind))).append(";strokeColor=none;")
                    .append("fontColor=#ffffff;fontSize=8;\" vertex=\"1\" parent=\"legend\">")
                    .append("<mxGeometry x=\"").append(number(cellX - x)).append("\" y=\"")
                    .append(number(cellY - y)).append("\" width=\"102\" height=\"16\" ")
                    .append("as=\"geometry\"/></mxCell>");
            index++;
        }
    }

    private static String number(double value) {
        return String.format(Locale.ROOT, "%.1f", value);
    }

    private static String escape(String value) {
        if (value == null) {
            return "";
        }
        return value.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
                .replace("\"", "&quot;").replace("'", "&apos;");
    }
}
