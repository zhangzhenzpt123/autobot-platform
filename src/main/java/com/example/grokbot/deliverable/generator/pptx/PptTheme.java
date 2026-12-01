package com.example.grokbot.deliverable.generator.pptx;

import java.awt.Color;
import java.util.Locale;

/**
 * Colour palette used by one deck. Themes are intentionally small (primary/secondary/background/
 * ink) and every colour is derived from the palette, so adding a new theme is a single declaration.
 */
public record PptTheme(String id, String label, Color primary, Color secondary, Color background,
        Color surface, Color ink, Color muted, Color line) {

    private static final PptTheme[] THEMES = {
        new PptTheme("violet", "紫罗兰", hex("#7c3aed"), hex("#a855f7"), hex("#f8f7ff"),
                hex("#ffffff"), hex("#0f172a"), hex("#64748b"), hex("#e9e5ff")),
        new PptTheme("ocean", "海洋蓝", hex("#0284c7"), hex("#06b6d4"), hex("#f0f9ff"),
                hex("#ffffff"), hex("#0f172a"), hex("#64748b"), hex("#dbeafe")),
        new PptTheme("forest", "森野绿", hex("#0f766e"), hex("#10b981"), hex("#f0fdfa"),
                hex("#ffffff"), hex("#0f172a"), hex("#64748b"), hex("#ccfbf1")),
        new PptTheme("sunset", "日落橙", hex("#ea580c"), hex("#f59e0b"), hex("#fff7ed"),
                hex("#ffffff"), hex("#1f2937"), hex("#78716c"), hex("#fed7aa")),
        new PptTheme("corporate", "商务蓝", hex("#1d4ed8"), hex("#3b82f6"), hex("#f8fafc"),
                hex("#ffffff"), hex("#0f172a"), hex("#475569"), hex("#dbe5f5")),
        new PptTheme("rose", "玫红", hex("#db2777"), hex("#fb7185"), hex("#fff1f2"),
                hex("#ffffff"), hex("#1f2937"), hex("#6b7280"), hex("#fecdd3")),
        new PptTheme("mono", "黑白极简", hex("#111827"), hex("#6b7280"), hex("#fafafa"),
                hex("#ffffff"), hex("#111827"), hex("#6b7280"), hex("#e5e7eb"))
    };

    public PptTheme {
        primary = primary == null ? hex("#7c3aed") : primary;
        secondary = secondary == null ? primary : secondary;
        background = background == null ? hex("#f8fafc") : background;
        surface = surface == null ? Color.WHITE : surface;
        ink = ink == null ? hex("#0f172a") : ink;
        muted = muted == null ? hex("#64748b") : muted;
        line = line == null ? hex("#e2e8f0") : line;
    }

    public static PptTheme of(String id) {
        if (id == null || id.isBlank()) {
            return THEMES[0];
        }
        String value = id.trim().toLowerCase(Locale.ROOT);
        for (PptTheme theme : THEMES) {
            if (theme.id.equals(value) || theme.label.toLowerCase(Locale.ROOT).equals(value)) {
                return theme;
            }
        }
        return switch (value) {
            case "purple", "violet" -> THEMES[0];
            case "blue", "cyan", "sky" -> THEMES[1];
            case "green", "emerald", "teal" -> THEMES[2];
            case "orange", "amber", "warm" -> THEMES[3];
            case "navy", "corp", "business" -> THEMES[4];
            case "pink", "magenta" -> THEMES[5];
            case "gray", "grey", "black", "minimal" -> THEMES[6];
            default -> THEMES[0];
        };
    }

    public static String[] ids() {
        String[] ids = new String[THEMES.length];
        for (int i = 0; i < THEMES.length; i++) {
            ids[i] = THEMES[i].id;
        }
        return ids;
    }

    /** Build a theme from one accent colour (used by the existing uiColor contract). */
    public static PptTheme custom(String accent) {
        Color primary = parseHex(accent);
        if (primary == null) {
            return THEMES[0];
        }
        Color secondary = mix(primary, Color.WHITE, 0.35);
        return new PptTheme("custom", "自定义", primary, secondary,
                mix(primary, Color.WHITE, 0.94), Color.WHITE, hex("#0f172a"),
                hex("#64748b"), mix(primary, Color.WHITE, 0.82));
    }

    /** Resolve theme id, accent override and the template's default theme. */
    public static PptTheme resolve(String themeId, String accent, String defaultThemeId) {
        if (themeId != null && !themeId.isBlank()) {
            PptTheme explicit = of(themeId);
            if (!"violet".equals(explicit.id()) || "violet".equalsIgnoreCase(themeId.trim())
                    || "紫罗兰".equals(themeId.trim())) {
                return explicit;
            }
        }
        Color custom = parseHex(accent);
        if (custom != null) {
            return custom(accent);
        }
        return of(defaultThemeId);
    }

    public String primaryHex() {
        return toHex(primary);
    }

    public String backgroundHex() {
        return toHex(background);
    }

    public String inkHex() {
        return toHex(ink);
    }

    public String mutedHex() {
        return toHex(muted);
    }

    public String surfaceHex() {
        return toHex(surface);
    }

    public String lineHex() {
        return toHex(line);
    }

    public Color softPrimary(int percent) {
        return mix(primary, Color.WHITE, percent / 100.0);
    }

    public static Color mix(Color base, Color other, double ratio) {
        double value = Math.max(0.0, Math.min(1.0, ratio));
        return new Color(
                (int) Math.round(base.getRed() * (1 - value) + other.getRed() * value),
                (int) Math.round(base.getGreen() * (1 - value) + other.getGreen() * value),
                (int) Math.round(base.getBlue() * (1 - value) + other.getBlue() * value));
    }

    public static Color parseHex(String value) {
        if (value == null) {
            return null;
        }
        String text = value.trim();
        if (!text.matches("^#?[0-9a-fA-F]{6}$")) {
            return null;
        }
        if (!text.startsWith("#")) {
            text = "#" + text;
        }
        return new Color(Integer.parseInt(text.substring(1, 3), 16),
                Integer.parseInt(text.substring(3, 5), 16),
                Integer.parseInt(text.substring(5, 7), 16));
    }

    public static String toHex(Color color) {
        return String.format("#%02x%02x%02x", color.getRed(), color.getGreen(), color.getBlue());
    }

    private static Color hex(String value) {
        return parseHex(value);
    }
}
