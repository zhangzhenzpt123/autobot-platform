package com.example.grokbot.deliverable.architecture;

import java.awt.Color;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/** Colour system for architecture diagrams. */
public record ArchitectureTheme(String id, Color background, Color surface, Color ink,
        Color muted, Color line, Color groupFill, Map<String, Color> kinds) {

    private static final Map<String, Color> KIND_COLORS = new LinkedHashMap<>();

    static {
        KIND_COLORS.put("client", hex("#2563eb"));
        KIND_COLORS.put("browser", hex("#2563eb"));
        KIND_COLORS.put("mobile", hex("#0284c7"));
        KIND_COLORS.put("user", hex("#65a30d"));
        KIND_COLORS.put("cdn", hex("#0891b2"));
        KIND_COLORS.put("gateway", hex("#7c3aed"));
        KIND_COLORS.put("service", hex("#0f766e"));
        KIND_COLORS.put("agent", hex("#0e7490"));
        KIND_COLORS.put("llm", hex("#9333ea"));
        KIND_COLORS.put("database", hex("#b45309"));
        KIND_COLORS.put("cache", hex("#d97706"));
        KIND_COLORS.put("queue", hex("#c2410c"));
        KIND_COLORS.put("storage", hex("#57534e"));
        KIND_COLORS.put("security", hex("#dc2626"));
        KIND_COLORS.put("observability", hex("#64748b"));
        KIND_COLORS.put("platform", hex("#334155"));
        KIND_COLORS.put("external", hex("#6b7280"));
        KIND_COLORS.put("cloud", hex("#0369a1"));
    }

    public ArchitectureTheme {
        kinds = kinds == null ? Map.of() : Map.copyOf(kinds);
    }

    public static ArchitectureTheme of(String id) {
        String value = id == null ? "blueprint" : id.trim().toLowerCase(Locale.ROOT);
        return switch (value) {
            case "slate", "mono", "monochrome" -> new ArchitectureTheme("slate",
                    hex("#f8fafc"), Color.WHITE, hex("#0f172a"), hex("#64748b"),
                    hex("#cbd5e1"), hex("#f1f5f9"), KIND_COLORS);
            case "teal", "forest", "green" -> new ArchitectureTheme("teal",
                    hex("#f0fdfa"), Color.WHITE, hex("#0f172a"), hex("#64748b"),
                    hex("#99f6e4"), hex("#ecfdf5"), KIND_COLORS);
            case "warm", "sunset", "orange" -> new ArchitectureTheme("warm",
                    hex("#fff7ed"), Color.WHITE, hex("#1f2937"), hex("#78716c"),
                    hex("#fed7aa"), hex("#fffbeb"), KIND_COLORS);
            case "dark", "night" -> new ArchitectureTheme("dark",
                    hex("#0b1220"), hex("#142033"), hex("#e2e8f0"), hex("#94a3b8"),
                    hex("#334155"), hex("#0f1a2b"), KIND_COLORS);
            default -> new ArchitectureTheme("blueprint", hex("#f4f7fb"), Color.WHITE,
                    hex("#0f172a"), hex("#64748b"), hex("#d6e0ef"), hex("#f8fbff"),
                    KIND_COLORS);
        };
    }

    public Color kind(String kind) {
        return kinds.getOrDefault(kind == null ? "service" : kind.toLowerCase(Locale.ROOT),
                hex("#0f766e"));
    }

    public Color tint(String kind, double ratio) {
        return mix(kind(kind), surface, ratio);
    }

    public Color groupStroke() {
        return line;
    }

    public static Color mix(Color base, Color other, double ratio) {
        double value = Math.max(0.0, Math.min(1.0, ratio));
        return new Color(
                (int) Math.round(base.getRed() * (1 - value) + other.getRed() * value),
                (int) Math.round(base.getGreen() * (1 - value) + other.getGreen() * value),
                (int) Math.round(base.getBlue() * (1 - value) + other.getBlue() * value));
    }

    public static String hex(Color color) {
        return String.format("#%02x%02x%02x", color.getRed(), color.getGreen(), color.getBlue());
    }

    private static Color hex(String value) {
        if (value == null || !value.matches("^#[0-9a-fA-F]{6}$")) {
            return Color.GRAY;
        }
        return new Color(Integer.parseInt(value.substring(1, 3), 16),
                Integer.parseInt(value.substring(3, 5), 16),
                Integer.parseInt(value.substring(5, 7), 16));
    }
}
