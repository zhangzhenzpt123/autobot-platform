package com.example.grokbot.deliverable;

import com.example.grokbot.common.enums.ArtifactType;
import java.util.Locale;

/**
 * Deliverable formats supported by the built-in deliverable bots. Each format owns a deterministic
 * template generator so the platform can always produce a valid, downloadable document even in
 * offline (deterministic model) mode.
 */
public enum DeliverableFormat {

    HTML("html", "HTML 网页", "html", "text/html", ArtifactType.DOCUMENT,
            "deliverable-html", "Generate a single-file HTML deliverable (standalone page with inline CSS)"),
    MARKDOWN("markdown", "Markdown 文档", "md", "text/markdown", ArtifactType.DOCUMENT,
            "deliverable-markdown", "Generate a Markdown document deliverable"),
    MINDMAP("mindmap", "思维导图", "mindmap.json", "application/vnd.autobot.mindmap+json",
            ArtifactType.DOCUMENT, "deliverable-mindmap",
            "Generate an XMind-style mind map with branches, notes, labels, markers and themes"),
    ARCHITECTURE("architecture", "系统架构图", "architecture.json",
            "application/vnd.autobot.architecture+json", ArtifactType.DOCUMENT,
            "deliverable-architecture",
            "Generate a professional C4-inspired system architecture diagram with layers, "
                    + "components, data flows and themes"),
    DRAWIO("drawio", "draw.io 图表", "drawio", "application/vnd.jgraph.mxfile", ArtifactType.DOCUMENT,
            "deliverable-drawio", "Generate any draw.io (mxfile XML) diagram deliverable"),
    EXCALIDRAW("excalidraw", "Excalidraw 白板", "excalidraw", "application/vnd.excalidraw+json", ArtifactType.DOCUMENT,
            "deliverable-excalidraw", "Generate an Excalidraw (.excalidraw JSON) whiteboard deliverable"),
    MERMAID("mermaid", "Mermaid 图表", "mmd", "text/vnd.mermaid", ArtifactType.DOCUMENT,
            "deliverable-mermaid", "Generate a Mermaid diagram (.mmd) deliverable"),
    OPEN_DESIGN("open-design", "Open Design 设计稿", "open-design.json", "application/vnd.opendesign+json", ArtifactType.DOCUMENT,
            "deliverable-open-design", "Generate an Open Design JSON UI/design deliverable"),
    SVG("svg", "SVG 矢量图", "svg", "image/svg+xml", ArtifactType.IMAGE,
            "deliverable-svg", "Generate an editable SVG vector illustration/diagram deliverable"),
    PPTX("pptx", "PowerPoint 演示文稿", "pptx",
            "application/vnd.openxmlformats-officedocument.presentationml.presentation",
            ArtifactType.DOCUMENT, "deliverable-pptx",
            "Generate a 16:9 PowerPoint deck with title, agenda, section slides and speaker notes");

    private final String id;
    private final String label;
    private final String extension;
    private final String mimeType;
    private final ArtifactType artifactType;
    private final String skillId;
    private final String description;

    DeliverableFormat(String id, String label, String extension, String mimeType,
            ArtifactType artifactType, String skillId, String description) {
        this.id = id;
        this.label = label;
        this.extension = extension;
        this.mimeType = mimeType;
        this.artifactType = artifactType;
        this.skillId = skillId;
        this.description = description;
    }

    public String id() {
        return id;
    }

    public String label() {
        return label;
    }

    public String extension() {
        return extension;
    }

    public String mimeType() {
        return mimeType;
    }

    public ArtifactType artifactType() {
        return artifactType;
    }

    public String skillId() {
        return skillId;
    }

    public String description() {
        return description;
    }

    public String fileName(String slug) {
        return slug + "." + extension;
    }

    /** Resolve a format by id/name/extension (case and separator tolerant). */
    public static DeliverableFormat from(String raw) {
        if (raw == null || raw.isBlank()) {
            return MARKDOWN;
        }
        String normalized = raw.trim().toLowerCase(Locale.ROOT)
                .replace("_", "-").replace(" ", "-");
        for (DeliverableFormat format : values()) {
            if (format.id.equals(normalized) || format.extension.equals(normalized)
                    || format.name().toLowerCase(Locale.ROOT).equals(normalized)) {
                return format;
            }
        }
        if (normalized.contains("ppt") || normalized.contains("slide")
                || normalized.contains("presentation") || normalized.contains("deck")) {
            return PPTX;
        }
        if (normalized.contains("draw")) {
            return DRAWIO;
        }
        if (normalized.contains("excal")) {
            return EXCALIDRAW;
        }
        if (normalized.contains("html")) {
            return HTML;
        }
        if (normalized.contains("mind") || normalized.contains("xmind")
                || normalized.contains("脑图") || normalized.contains("思维导图")
                || normalized.contains("mindmap")) {
            return MINDMAP;
        }
        if (normalized.contains("architecture") || normalized.equals("arch")
                || normalized.contains("系统架构") || normalized.contains("技术架构")
                || normalized.contains("部署架构") || normalized.contains("微服务架构")
                || normalized.contains("架构图")) {
            return ARCHITECTURE;
        }
        if (normalized.contains("markdown") || normalized.contains("md")) {
            return MARKDOWN;
        }
        throw new com.example.grokbot.common.error.InvalidRequestException(
                "Unsupported deliverable format: " + raw
                        + " (supported: html, markdown, mindmap, architecture, drawio, "
                        + "excalidraw, mermaid, open-design, svg, pptx)");
    }

    public static DeliverableFormat fromNullable(String raw) {
        return raw == null || raw.isBlank() ? null : from(raw);
    }
}