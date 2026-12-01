package com.example.grokbot.deliverable.architecture;

import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/** Standalone SVG renderer for architecture documents. */
public final class ArchitectureSvgRenderer {

    private static final Map<String, String> ABBREVIATIONS = new LinkedHashMap<>();

    static {
        ABBREVIATIONS.put("client", "UI");
        ABBREVIATIONS.put("browser", "UI");
        ABBREVIATIONS.put("mobile", "APP");
        ABBREVIATIONS.put("user", "USER");
        ABBREVIATIONS.put("cdn", "CDN");
        ABBREVIATIONS.put("gateway", "API");
        ABBREVIATIONS.put("service", "SVC");
        ABBREVIATIONS.put("agent", "AGT");
        ABBREVIATIONS.put("llm", "LLM");
        ABBREVIATIONS.put("database", "DB");
        ABBREVIATIONS.put("cache", "CACHE");
        ABBREVIATIONS.put("queue", "MQ");
        ABBREVIATIONS.put("storage", "S3");
        ABBREVIATIONS.put("security", "SEC");
        ABBREVIATIONS.put("observability", "OBS");
        ABBREVIATIONS.put("platform", "OPS");
        ABBREVIATIONS.put("external", "EXT");
        ABBREVIATIONS.put("cloud", "CLOUD");
    }

    private ArchitectureSvgRenderer() {
    }

    public static String render(ArchitectureDocument document) {
        ArchitectureLayout.Layout layout = ArchitectureLayout.compute(document);
        ArchitectureTheme theme = ArchitectureTheme.of(document.style().theme());
        StringBuilder svg = new StringBuilder();
        svg.append("<svg xmlns=\"http://www.w3.org/2000/svg\" viewBox=\"0 0 ")
                .append(number(layout.width())).append(' ').append(number(layout.height()))
                .append("\" role=\"img\" aria-label=\"").append(escape(document.title()))
                .append("\">");
        svg.append("<defs><marker id=\"arch-arrow\" viewBox=\"0 0 10 10\" refX=\"9\" refY=\"5\" ")
                .append("markerWidth=\"7\" markerHeight=\"7\" orient=\"auto\">")
                .append("<path d=\"M0,0 L10,5 L0,10 z\" fill=\"#64748b\"/></marker></defs>");
        svg.append("<rect width=\"100%\" height=\"100%\" fill=\"")
                .append(ArchitectureTheme.hex(theme.background())).append("\"/>");
        svg.append("<text x=\"40\" y=\"48\" font-family=\"Arial, PingFang SC, Microsoft YaHei, sans-serif\" ")
                .append("font-size=\"24\" font-weight=\"700\" fill=\"")
                .append(ArchitectureTheme.hex(theme.ink())).append("\">")
                .append(escape(document.title())).append("</text>");
        if (!document.description().isBlank()) {
            svg.append("<text x=\"40\" y=\"72\" font-family=\"Arial, PingFang SC, Microsoft YaHei, sans-serif\" ")
                    .append("font-size=\"12\" fill=\"")
                    .append(ArchitectureTheme.hex(theme.muted())).append("\">")
                    .append(escape(truncate(document.description(), 120))).append("</text>");
        }
        svg.append("<text x=\"").append(number(layout.width() - 40))
                .append("\" y=\"48\" text-anchor=\"end\" font-family=\"Arial, sans-serif\" ")
                .append("font-size=\"10\" fill=\"").append(ArchitectureTheme.hex(theme.muted()))
                .append("\">AutoBot · System Architecture</text>");

        for (ArchitectureLayout.GroupBox group : layout.groups()) {
            svg.append("<rect x=\"").append(number(group.x())).append("\" y=\"")
                    .append(number(group.y())).append("\" width=\"").append(number(group.width()))
                    .append("\" height=\"").append(number(group.height()))
                    .append("\" rx=\"14\" fill=\"").append(ArchitectureTheme.hex(theme.groupFill()))
                    .append("\" stroke=\"").append(ArchitectureTheme.hex(theme.groupStroke()))
                    .append("\" stroke-dasharray=\"5 5\"/>");
            svg.append("<text x=\"").append(number(group.x() + 16)).append("\" y=\"")
                    .append(number(group.y() + 24))
                    .append("\" font-family=\"Arial, PingFang SC, Microsoft YaHei, sans-serif\" ")
                    .append("font-size=\"12\" font-weight=\"700\" fill=\"")
                    .append(ArchitectureTheme.hex(theme.ink())).append("\">")
                    .append(escape(group.title())).append("</text>");
        }

        for (ArchitectureLayout.EdgePath edge : layout.edges()) {
            String color = ArchitectureTheme.hex(theme.kind(edge.edge().kind()));
            boolean dashed = "async".equalsIgnoreCase(edge.edge().kind())
                    || "event".equalsIgnoreCase(edge.edge().kind());
            svg.append("<path d=\"").append(edge.path()).append("\" fill=\"none\" stroke=\"")
                    .append(color).append("\" stroke-width=\"1.7\"")
                    .append(dashed ? " stroke-dasharray=\"6 4\"" : "")
                    .append(" marker-end=\"url(#arch-arrow)\"/>");
            String label = edge.edge().label();
            if (label == null || label.isBlank()) {
                label = edge.edge().protocol();
            }
            if (label != null && !label.isBlank()) {
                svg.append(labelBadge(edge, label, theme));
            }
        }

        for (ArchitectureLayout.NodeBox box : layout.nodes()) {
            node(svg, box, theme);
        }

        if (document.style().showLegend() && !layout.usedKinds().isEmpty()) {
            legend(svg, layout, theme);
        }
        svg.append("<text x=\"").append(number(layout.width() - 40)).append("\" y=\"")
                .append(number(layout.height() - 14))
                .append("\" text-anchor=\"end\" font-family=\"Arial, sans-serif\" font-size=\"9\" fill=\"")
                .append(ArchitectureTheme.hex(theme.muted())).append("\">AutoBot Architecture</text>");
        svg.append("</svg>");
        return svg.toString();
    }

    private static void node(StringBuilder svg, ArchitectureLayout.NodeBox box,
            ArchitectureTheme theme) {
        ArchitectureDocument.Node node = box.node();
        String color = ArchitectureTheme.hex(theme.kind(node.kind()));
        String fill = ArchitectureTheme.hex(theme.tint(node.kind(), 0.94));
        String ink = ArchitectureTheme.hex(theme.ink());
        String muted = ArchitectureTheme.hex(theme.muted());
        svg.append("<g><title>").append(escape(node.title())).append(' ')
                .append(escape(node.subtitle())).append("</title>");
        svg.append("<rect x=\"").append(number(box.x())).append("\" y=\"").append(number(box.y()))
                .append("\" width=\"").append(number(box.width())).append("\" height=\"")
                .append(number(box.height())).append("\" rx=\"10\" fill=\"").append(fill)
                .append("\" stroke=\"").append(color).append("\" stroke-width=\"1.4\"/>");
        svg.append("<rect x=\"").append(number(box.x())).append("\" y=\"")
                .append(number(box.y() + 10)).append("\" width=\"4\" height=\"")
                .append(number(box.height() - 20)).append("\" rx=\"2\" fill=\"").append(color)
                .append("\"/>");
        svg.append("<rect x=\"").append(number(box.x() + 14)).append("\" y=\"")
                .append(number(box.y() + 17)).append("\" width=\"34\" height=\"34\" rx=\"8\" fill=\"")
                .append(color).append("\"/>");
        svg.append("<text x=\"").append(number(box.x() + 31)).append("\" y=\"")
                .append(number(box.y() + 38))
                .append("\" text-anchor=\"middle\" font-family=\"Arial, sans-serif\" font-size=\"9\" ")
                .append("font-weight=\"700\" fill=\"#ffffff\">").append(abbreviation(node.kind()))
                .append("</text>");
        svg.append("<text x=\"").append(number(box.x() + 58)).append("\" y=\"")
                .append(number(box.y() + 28))
                .append("\" font-family=\"Arial, PingFang SC, Microsoft YaHei, sans-serif\" ")
                .append("font-size=\"12.5\" font-weight=\"700\" fill=\"").append(ink)
                .append("\">").append(escape(truncate(node.title(), 24))).append("</text>");
        String sub = !node.subtitle().isBlank() ? node.subtitle() : node.tech();
        if (!sub.isBlank()) {
            svg.append("<text x=\"").append(number(box.x() + 58)).append("\" y=\"")
                    .append(number(box.y() + 45))
                    .append("\" font-family=\"Arial, PingFang SC, Microsoft YaHei, sans-serif\" ")
                    .append("font-size=\"9.5\" fill=\"").append(muted).append("\">")
                    .append(escape(truncate(sub, 32))).append("</text>");
        }
        if (!node.tech().isBlank() && !node.tech().equals(sub)) {
            svg.append("<text x=\"").append(number(box.x() + 58)).append("\" y=\"")
                    .append(number(box.y() + 59))
                    .append("\" font-family=\"Arial, PingFang SC, Microsoft YaHei, sans-serif\" ")
                    .append("font-size=\"8.5\" fill=\"").append(muted).append("\">")
                    .append(escape(truncate(node.tech(), 34))).append("</text>");
        }
        if (!node.tags().isEmpty()) {
            String tag = String.join(" · ", node.tags().subList(0, Math.min(2, node.tags().size())));
            svg.append("<text x=\"").append(number(box.x() + box.width() - 10)).append("\" y=\"")
                    .append(number(box.y() + box.height() - 10))
                    .append("\" text-anchor=\"end\" font-family=\"Arial, sans-serif\" font-size=\"8\" ")
                    .append("fill=\"").append(color).append("\">").append(escape(truncate(tag, 20)))
                    .append("</text>");
        }
        svg.append("</g>");
    }

    private static String labelBadge(ArchitectureLayout.EdgePath edge, String label,
            ArchitectureTheme theme) {
        double width = Math.max(34, Math.min(160, label.length() * 6.8 + 16));
        double x = edge.labelX() - width / 2;
        double y = edge.labelY() - 10;
        return "<g><rect x=\"" + number(x) + "\" y=\"" + number(y) + "\" width=\""
                + number(width) + "\" height=\"18\" rx=\"9\" fill=\""
                + ArchitectureTheme.hex(theme.surface()) + "\" stroke=\""
                + ArchitectureTheme.hex(theme.line()) + "\"/><text x=\""
                + number(edge.labelX()) + "\" y=\"" + number(edge.labelY() + 3)
                + "\" text-anchor=\"middle\" font-family=\"Arial, PingFang SC, Microsoft YaHei, sans-serif\" "
                + "font-size=\"9\" fill=\"" + ArchitectureTheme.hex(theme.muted()) + "\">"
                + escape(truncate(label, 26)) + "</text></g>";
    }

    private static void legend(StringBuilder svg, ArchitectureLayout.Layout layout,
            ArchitectureTheme theme) {
        double x = 40;
        double y = layout.height() - 86;
        svg.append("<rect x=\"").append(number(x)).append("\" y=\"").append(number(y))
                .append("\" width=\"").append(number(Math.min(760, layout.width() - 80)))
                .append("\" height=\"56\" rx=\"10\" fill=\"")
                .append(ArchitectureTheme.hex(theme.surface())).append("\" stroke=\"")
                .append(ArchitectureTheme.hex(theme.line())).append("\"/>");
        svg.append("<text x=\"").append(number(x + 16)).append("\" y=\"").append(number(y + 22))
                .append("\" font-family=\"Arial, sans-serif\" font-size=\"10\" font-weight=\"700\" fill=\"")
                .append(ArchitectureTheme.hex(theme.ink())).append("\">图例</text>");
        double cursor = x + 66;
        double rowY = y + 20;
        int index = 0;
        for (String kind : layout.usedKinds()) {
            if (index > 0 && index % 6 == 0) {
                rowY += 22;
                cursor = x + 16;
            }
            svg.append("<circle cx=\"").append(number(cursor + 5)).append("\" cy=\"")
                    .append(number(rowY)).append("\" r=\"4\" fill=\"")
                    .append(ArchitectureTheme.hex(theme.kind(kind))).append("\"/>");
            svg.append("<text x=\"").append(number(cursor + 14)).append("\" y=\"")
                    .append(number(rowY + 4))
                    .append("\" font-family=\"Arial, PingFang SC, Microsoft YaHei, sans-serif\" ")
                    .append("font-size=\"9\" fill=\"").append(ArchitectureTheme.hex(theme.muted()))
                    .append("\">").append(escape(kindLabel(kind))).append("</text>");
            cursor += 112;
            index++;
        }
    }

    public static String kindLabel(String kind) {
        return switch (kind == null ? "" : kind.toLowerCase(Locale.ROOT)) {
            case "client", "browser" -> "客户端";
            case "mobile" -> "移动端";
            case "user" -> "用户";
            case "cdn" -> "CDN";
            case "gateway" -> "网关";
            case "service" -> "服务";
            case "agent" -> "Agent";
            case "llm" -> "大模型";
            case "database" -> "数据库";
            case "cache" -> "缓存";
            case "queue" -> "消息队列";
            case "storage" -> "对象存储";
            case "security" -> "安全";
            case "observability" -> "可观测";
            case "platform" -> "平台";
            case "external" -> "外部系统";
            case "cloud" -> "云服务";
            default -> kind == null ? "组件" : kind;
        };
    }

    public static String abbreviation(String kind) {
        return ABBREVIATIONS.getOrDefault(kind == null ? "" : kind.toLowerCase(Locale.ROOT),
                "SVC");
    }

    private static String truncate(String value, int max) {
        if (value == null) {
            return "";
        }
        return value.length() <= max ? value : value.substring(0, Math.max(0, max - 1)) + "…";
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
