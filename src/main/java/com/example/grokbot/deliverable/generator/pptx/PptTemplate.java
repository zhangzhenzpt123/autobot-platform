package com.example.grokbot.deliverable.generator.pptx;

import java.util.Locale;

/**
 * Visual template for the PowerPoint renderer. Each template owns a distinct cover, content and
 * closing layout, so a deck can be switched between a Gamma-like card deck, a minimal executive
 * deck, a dark tech deck, an editorial deck or a bold creative deck without changing the slide
 * Markdown contract.
 */
public enum PptTemplate {

    AURORA("aurora", "极光卡片", "渐变封面 + 圆角内容卡片 + 大图标", "violet"),
    EXECUTIVE("executive", "商务极简", "白底、左侧强调线、编号章节", "corporate"),
    TECH("tech", "科技深色", "深色网格封面 + 霓虹强调色 + 等宽标签", "ocean"),
    EDITORIAL("editorial", "杂志排版", "衬线大标题、细线分栏、留白", "mono"),
    CREATIVE("creative", "创意色块", "高饱和色块、不对称版式、彩色面板", "sunset");

    private final String id;
    private final String label;
    private final String description;
    private final String defaultTheme;

    PptTemplate(String id, String label, String description, String defaultTheme) {
        this.id = id;
        this.label = label;
        this.description = description;
        this.defaultTheme = defaultTheme;
    }

    public String id() {
        return id;
    }

    public String label() {
        return label;
    }

    public String description() {
        return description;
    }

    public String defaultTheme() {
        return defaultTheme;
    }

    /** Resolve an id/label/alias; unknown values fall back to AURORA. */
    public static PptTemplate from(String raw) {
        if (raw == null || raw.isBlank()) {
            return AURORA;
        }
        String value = raw.trim().toLowerCase(Locale.ROOT)
                .replace("_", "-").replace(" ", "-");
        for (PptTemplate template : values()) {
            if (template.id.equals(value) || template.label.toLowerCase(Locale.ROOT).equals(value)) {
                return template;
            }
        }
        return switch (value) {
            case "gamma", "card", "cards", "default" -> AURORA;
            case "business", "minimal", "classic", "corp" -> EXECUTIVE;
            case "dark", "neon", "developer", "engineering" -> TECH;
            case "magazine", "editorial-serif", "print" -> EDITORIAL;
            case "bold", "color", "colorful", "playful", "vibrant" -> CREATIVE;
            default -> AURORA;
        };
    }
}
