package com.example.grokbot.deliverable.generator.pptx;

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.GradientPaint;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.geom.Arc2D;
import java.awt.geom.Ellipse2D;
import java.awt.geom.Line2D;
import java.awt.geom.Path2D;
import java.awt.geom.RoundRectangle2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import javax.imageio.ImageIO;

/**
 * Deterministic, dependency-free icon and illustration renderer using Java2D.
 *
 * <p>Icons are rendered as small rounded badges with a white glyph and inserted as PNG pictures,
 * which works in PowerPoint, WPS and LibreOffice without font/emoji support. Cover illustrations
 * are abstract generated artwork per template, so a deck always has a visual identity even when
 * no external image service is configured. Third-party assets can still be supplied through
 * {@code pptAssets} in request metadata.
 */
public final class PptxIconLibrary {

    private static final Map<String, byte[]> ICON_CACHE = new ConcurrentHashMap<>();
    private static final Map<String, byte[]> ART_CACHE = new ConcurrentHashMap<>();

    private PptxIconLibrary() {
    }

    /** Pick a semantic icon for a slide title. */
    public static String iconForTitle(String title) {
        String text = title == null ? "" : title.toLowerCase(Locale.ROOT);
        if (contains(text, "市场", "增长", "销售", "营收", "数据", "指标", "market", "growth",
                "revenue", "metric", "kpi")) {
            return "chart";
        }
        if (contains(text, "用户", "客户", "团队", "组织", "人群", "user", "customer", "team",
                "audience")) {
            return "users";
        }
        if (contains(text, "风险", "安全", "合规", "防护", "risk", "security", "compliance")) {
            return "shield";
        }
        if (contains(text, "目标", "愿景", "使命", "goal", "vision", "mission", "okr")) {
            return "target";
        }
        if (contains(text, "方案", "创意", "灵感", "想法", "solution", "idea", "creative",
                "highlight", "亮点")) {
            return "bulb";
        }
        if (contains(text, "路线", "计划", "里程碑", "roadmap", "plan", "milestone", "timeline")) {
            return "map";
        }
        if (contains(text, "流程", "架构", "系统", "模块", "flow", "architecture", "system",
                "pipeline", "runtime")) {
            return "flow";
        }
        if (contains(text, "云", "部署", "基础设施", "cloud", "infra", "devops")) {
            return "cloud";
        }
        if (contains(text, "数据", "存储", "database", "data", "store", "warehouse")) {
            return "database";
        }
        if (contains(text, "时间", "进度", "周期", "time", "schedule", "cycle")) {
            return "clock";
        }
        if (contains(text, "成本", "预算", "价格", "coin", "cost", "budget", "price")) {
            return "coins";
        }
        if (contains(text, "支付", "商业", "business", "payment", "monetize", "商业化")) {
            return "card";
        }
        if (contains(text, "学习", "知识", "文档", "book", "knowledge", "doc", "guide")) {
            return "book";
        }
        if (contains(text, "全球", "国际", "global", "international")) {
            return "globe";
        }
        if (contains(text, "结论", "下一步", "行动", "决策", "conclusion", "next", "action",
                "decision")) {
            return "flag";
        }
        if (contains(text, "完成", "成功", "验证", "done", "success", "check", "verified")) {
            return "check";
        }
        if (contains(text, "问题", "警告", "warning", "issue", "blocker")) {
            return "warning";
        }
        return "spark";
    }

    /** Render a square icon badge PNG. */
    public static byte[] iconPng(String icon, Color accent, int size) {
        String key = icon + "|" + accent.getRGB() + "|" + size;
        return ICON_CACHE.computeIfAbsent(key, ignored -> renderIcon(icon, accent, size));
    }

    private static byte[] renderIcon(String icon, Color accent, int size) {
        int dimension = Math.max(64, size);
        BufferedImage image = new BufferedImage(dimension, dimension,
                BufferedImage.TYPE_INT_ARGB);
        Graphics2D graphics = image.createGraphics();
        try {
            graphics.setRenderingHint(RenderingHints.KEY_ANTIALIASING,
                    RenderingHints.VALUE_ANTIALIAS_ON);
            graphics.setColor(accent);
            graphics.fill(new RoundRectangle2D.Double(0, 0, dimension, dimension,
                    dimension * 0.28, dimension * 0.28));
            graphics.setColor(new Color(255, 255, 255, 32));
            graphics.fill(new Ellipse2D.Double(dimension * 0.42, -dimension * 0.18,
                    dimension * 0.82, dimension * 0.82));
            graphics.setColor(Color.WHITE);
            graphics.setStroke(new BasicStroke(dimension * 0.07f, BasicStroke.CAP_ROUND,
                    BasicStroke.JOIN_ROUND));
            drawSymbol(graphics, icon == null ? "spark" : icon, dimension);
        } finally {
            graphics.dispose();
        }
        return toPng(image);
    }

    /** Render a cover/closing illustration. */
    public static byte[] illustration(PptTheme theme, PptTemplate template, int width, int height,
            boolean cover) {
        String key = theme.id() + "|" + theme.primaryHex() + "|" + template.id() + "|" + width
                + "x" + height + "|" + cover;
        return ART_CACHE.computeIfAbsent(key, ignored -> renderIllustration(theme, template, width,
                height, cover));
    }

    private static byte[] renderIllustration(PptTheme theme, PptTemplate template, int width,
            int height, boolean cover) {
        BufferedImage image = new BufferedImage(Math.max(320, width), Math.max(180, height),
                BufferedImage.TYPE_INT_RGB);
        Graphics2D g = image.createGraphics();
        int w = image.getWidth();
        int h = image.getHeight();
        try {
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING,
                    RenderingHints.VALUE_ANTIALIAS_ON);
            switch (template) {
                case TECH -> drawTech(g, theme, w, h);
                case EXECUTIVE -> drawExecutive(g, theme, w, h);
                case EDITORIAL -> drawEditorial(g, theme, w, h);
                case CREATIVE -> drawCreative(g, theme, w, h);
                default -> drawAurora(g, theme, w, h);
            }
            if (!cover) {
                g.setColor(new Color(255, 255, 255, 36));
                g.fillRect(0, h - 8, w, 8);
            }
        } finally {
            g.dispose();
        }
        return toPng(image);
    }

    private static void drawAurora(Graphics2D g, PptTheme theme, int w, int h) {
        g.setPaint(new GradientPaint(0, 0, theme.primary(), w, h, theme.secondary()));
        g.fillRect(0, 0, w, h);
        g.setColor(new Color(255, 255, 255, 32));
        g.fill(new Ellipse2D.Double(w * 0.48, -h * 0.35, w * 0.8, h * 0.9));
        g.setColor(new Color(255, 255, 255, 24));
        g.fill(new Ellipse2D.Double(w * 0.62, h * 0.25, w * 0.55, h * 0.7));
        g.setColor(new Color(15, 23, 42, 26));
        Path2D wave = new Path2D.Double();
        wave.moveTo(0, h * 0.82);
        wave.curveTo(w * 0.2, h * 0.66, w * 0.4, h * 0.98, w * 0.62, h * 0.78);
        wave.curveTo(w * 0.82, h * 0.6, w * 0.92, h * 0.72, w, h * 0.66);
        wave.lineTo(w, h);
        wave.lineTo(0, h);
        wave.closePath();
        g.fill(wave);
        g.setColor(new Color(255, 255, 255, 55));
        g.setStroke(new BasicStroke(Math.max(2, w * 0.003f)));
        for (int i = 0; i < 3; i++) {
            g.draw(new Arc2D.Double(w * 0.5 + i * w * 0.06, -h * 0.36 + i * h * 0.06,
                    w * 0.62, h * 0.78, 200, 90, Arc2D.OPEN));
        }
    }

    private static void drawTech(Graphics2D g, PptTheme theme, int w, int h) {
        g.setColor(new Color(8, 15, 30));
        g.fillRect(0, 0, w, h);
        g.setColor(new Color(56, 189, 248, 30));
        g.setStroke(new BasicStroke(1));
        int step = Math.max(24, w / 28);
        for (int x = 0; x < w; x += step) {
            g.drawLine(x, 0, x, h);
        }
        for (int y = 0; y < h; y += step) {
            g.drawLine(0, y, w, y);
        }
        g.setColor(new Color(56, 189, 248, 46));
        g.fill(new Ellipse2D.Double(w * 0.56, -h * 0.2, w * 0.6, h * 0.6));
        g.setColor(new Color(theme.secondary().getRed(), theme.secondary().getGreen(),
                theme.secondary().getBlue(), 70));
        g.fill(new Ellipse2D.Double(w * 0.7, h * 0.52, w * 0.3, w * 0.3));
        g.setColor(new Color(theme.primary().getRed(), theme.primary().getGreen(),
                theme.primary().getBlue(), 120));
        g.setStroke(new BasicStroke(Math.max(2, w * 0.004f)));
        g.drawLine((int) (w * 0.52), (int) (h * 0.72), (int) (w * 0.92), (int) (h * 0.24));
        g.drawLine((int) (w * 0.58), (int) (h * 0.82), (int) (w * 0.98), (int) (h * 0.34));
        g.setColor(new Color(255, 255, 255, 22));
        g.fillRect(0, (int) (h * 0.86), w, h);
    }

    private static void drawExecutive(Graphics2D g, PptTheme theme, int w, int h) {
        g.setColor(theme.background());
        g.fillRect(0, 0, w, h);
        g.setColor(theme.softPrimary(94));
        g.fill(new Ellipse2D.Double(w * 0.56, -h * 0.2, w * 0.58, w * 0.58));
        g.setColor(theme.line());
        g.setStroke(new BasicStroke(Math.max(1, w * 0.0016f)));
        for (int i = 1; i <= 4; i++) {
            g.drawLine((int) (w * 0.56), (int) (h * 0.12 + i * h * 0.16),
                    (int) (w * 0.96), (int) (h * 0.12 + i * h * 0.16));
        }
        g.setColor(theme.primary());
        g.fillRect(0, 0, (int) (w * 0.018), h);
        g.fillRoundRect((int) (w * 0.84), (int) (h * 0.08), (int) (w * 0.08),
                (int) (h * 0.008), 4, 4);
    }

    private static void drawEditorial(Graphics2D g, PptTheme theme, int w, int h) {
        g.setColor(new Color(250, 246, 238));
        g.fillRect(0, 0, w, h);
        g.setColor(theme.softPrimary(86));
        g.fill(new Arc2D.Double(w * 0.48, -h * 0.42, w * 0.75, h * 0.95, 180, 180,
                Arc2D.PIE));
        g.setColor(theme.muted());
        g.setStroke(new BasicStroke(Math.max(1, w * 0.0014f)));
        g.drawLine((int) (w * 0.06), (int) (h * 0.2), (int) (w * 0.52), (int) (h * 0.2));
        g.drawLine((int) (w * 0.06), (int) (h * 0.82), (int) (w * 0.52), (int) (h * 0.82));
        g.setColor(theme.primary());
        g.fillRect((int) (w * 0.06), (int) (h * 0.2), (int) (w * 0.06), 4);
        g.setColor(theme.softPrimary(80));
        g.fillRect((int) (w * 0.06), (int) (h * 0.3), (int) (w * 0.16), (int) (h * 0.22));
    }

    private static void drawCreative(Graphics2D g, PptTheme theme, int w, int h) {
        g.setColor(theme.primary());
        g.fillRect(0, 0, w, h);
        g.setColor(theme.secondary());
        Path2D block = new Path2D.Double();
        block.moveTo(w * 0.48, 0);
        block.lineTo(w, 0);
        block.lineTo(w, h);
        block.lineTo(w * 0.72, h);
        block.closePath();
        g.fill(block);
        g.setColor(new Color(255, 255, 255, 230));
        g.fill(new Ellipse2D.Double(w * 0.66, h * 0.22, w * 0.2, w * 0.2));
        g.setColor(new Color(255, 255, 255, 45));
        g.fill(new Ellipse2D.Double(w * 0.54, h * 0.62, w * 0.22, w * 0.22));
        g.setColor(new Color(17, 24, 39, 40));
        g.fillRect(0, (int) (h * 0.88), w, h);
    }

    private static void drawSymbol(Graphics2D g, String icon, int size) {
        double u = size / 100.0;
        switch (icon) {
            case "chart" -> {
                g.fill(new RoundRectangle2D.Double(24 * u, 56 * u, 12 * u, 24 * u, 3 * u, 3 * u));
                g.fill(new RoundRectangle2D.Double(44 * u, 40 * u, 12 * u, 40 * u, 3 * u, 3 * u));
                g.fill(new RoundRectangle2D.Double(64 * u, 26 * u, 12 * u, 54 * u, 3 * u, 3 * u));
                g.setStroke(new BasicStroke((float) (3 * u), BasicStroke.CAP_ROUND,
                        BasicStroke.JOIN_ROUND));
                g.draw(new Line2D.Double(24 * u, 28 * u, 44 * u, 22 * u));
                g.draw(new Line2D.Double(44 * u, 22 * u, 64 * u, 14 * u));
            }
            case "users" -> {
                g.fill(new Ellipse2D.Double(28 * u, 24 * u, 20 * u, 20 * u));
                g.fill(new Ellipse2D.Double(54 * u, 30 * u, 16 * u, 16 * u));
                g.fill(new Arc2D.Double(18 * u, 44 * u, 40 * u, 42 * u, 0, 180, Arc2D.PIE));
                g.fill(new Arc2D.Double(50 * u, 48 * u, 30 * u, 34 * u, 0, 180, Arc2D.PIE));
            }
            case "shield" -> {
                Path2D shield = new Path2D.Double();
                shield.moveTo(50 * u, 14 * u);
                shield.lineTo(80 * u, 26 * u);
                shield.lineTo(80 * u, 50 * u);
                shield.quadTo(80 * u, 78 * u, 50 * u, 88 * u);
                shield.quadTo(20 * u, 78 * u, 20 * u, 50 * u);
                shield.lineTo(20 * u, 26 * u);
                shield.closePath();
                g.fill(shield);
                g.setColor(new Color(0, 0, 0, 70));
                g.setStroke(new BasicStroke((float) (5 * u), BasicStroke.CAP_ROUND,
                        BasicStroke.JOIN_ROUND));
                Path2D check = new Path2D.Double();
                check.moveTo(36 * u, 50 * u);
                check.lineTo(46 * u, 60 * u);
                check.lineTo(66 * u, 38 * u);
                g.draw(check);
            }
            case "target" -> {
                g.setStroke(new BasicStroke((float) (5 * u), BasicStroke.CAP_ROUND,
                        BasicStroke.JOIN_ROUND));
                g.draw(new Ellipse2D.Double(20 * u, 20 * u, 60 * u, 60 * u));
                g.draw(new Ellipse2D.Double(34 * u, 34 * u, 32 * u, 32 * u));
                g.fill(new Ellipse2D.Double(45 * u, 45 * u, 10 * u, 10 * u));
            }
            case "bulb" -> {
                g.fill(new Ellipse2D.Double(28 * u, 18 * u, 44 * u, 44 * u));
                g.fill(new RoundRectangle2D.Double(40 * u, 60 * u, 20 * u, 10 * u, 3 * u, 3 * u));
                g.fill(new RoundRectangle2D.Double(41 * u, 73 * u, 18 * u, 6 * u, 3 * u, 3 * u));
                g.setStroke(new BasicStroke((float) (3 * u), BasicStroke.CAP_ROUND,
                        BasicStroke.JOIN_ROUND));
                g.drawLine((int) (24 * u), (int) (22 * u), (int) (18 * u), (int) (16 * u));
                g.drawLine((int) (76 * u), (int) (22 * u), (int) (82 * u), (int) (16 * u));
                g.drawLine((int) (16 * u), (int) (42 * u), (int) (8 * u), (int) (42 * u));
            }
            case "flow" -> {
                g.fill(new RoundRectangle2D.Double(16 * u, 18 * u, 28 * u, 20 * u, 4 * u, 4 * u));
                g.fill(new RoundRectangle2D.Double(56 * u, 40 * u, 28 * u, 20 * u, 4 * u, 4 * u));
                g.fill(new RoundRectangle2D.Double(16 * u, 64 * u, 28 * u, 20 * u, 4 * u, 4 * u));
                g.setStroke(new BasicStroke((float) (4 * u), BasicStroke.CAP_ROUND,
                        BasicStroke.JOIN_ROUND));
                g.draw(new Line2D.Double(44 * u, 28 * u, 58 * u, 28 * u));
                g.draw(new Line2D.Double(70 * u, 38 * u, 70 * u, 48 * u));
                g.draw(new Line2D.Double(56 * u, 50 * u, 44 * u, 70 * u));
            }
            case "cloud" -> {
                g.fill(new Ellipse2D.Double(18 * u, 42 * u, 34 * u, 26 * u));
                g.fill(new Ellipse2D.Double(36 * u, 28 * u, 34 * u, 34 * u));
                g.fill(new Ellipse2D.Double(54 * u, 40 * u, 28 * u, 26 * u));
                g.fill(new RoundRectangle2D.Double(24 * u, 52 * u, 52 * u, 18 * u, 8 * u, 8 * u));
            }
            case "database" -> {
                g.setStroke(new BasicStroke((float) (4 * u), BasicStroke.CAP_ROUND,
                        BasicStroke.JOIN_ROUND));
                g.draw(new Ellipse2D.Double(24 * u, 18 * u, 52 * u, 20 * u));
                g.draw(new Ellipse2D.Double(24 * u, 56 * u, 52 * u, 20 * u));
                g.draw(new Line2D.Double(24 * u, 28 * u, 24 * u, 66 * u));
                g.draw(new Line2D.Double(76 * u, 28 * u, 76 * u, 66 * u));
                g.draw(new Ellipse2D.Double(24 * u, 37 * u, 52 * u, 20 * u));
            }
            case "lock" -> {
                g.fill(new RoundRectangle2D.Double(28 * u, 44 * u, 44 * u, 36 * u, 6 * u, 6 * u));
                g.setStroke(new BasicStroke((float) (6 * u), BasicStroke.CAP_ROUND,
                        BasicStroke.JOIN_ROUND));
                g.draw(new Arc2D.Double(34 * u, 20 * u, 32 * u, 36 * u, 0, 180, Arc2D.OPEN));
            }
            case "clock" -> {
                g.setStroke(new BasicStroke((float) (5 * u), BasicStroke.CAP_ROUND,
                        BasicStroke.JOIN_ROUND));
                g.draw(new Ellipse2D.Double(18 * u, 18 * u, 64 * u, 64 * u));
                g.draw(new Line2D.Double(50 * u, 32 * u, 50 * u, 52 * u));
                g.draw(new Line2D.Double(50 * u, 52 * u, 64 * u, 60 * u));
            }
            case "check" -> {
                g.setStroke(new BasicStroke((float) (8 * u), BasicStroke.CAP_ROUND,
                        BasicStroke.JOIN_ROUND));
                Path2D check = new Path2D.Double();
                check.moveTo(22 * u, 52 * u);
                check.lineTo(42 * u, 70 * u);
                check.lineTo(80 * u, 28 * u);
                g.draw(check);
            }
            case "warning" -> {
                Path2D triangle = new Path2D.Double();
                triangle.moveTo(50 * u, 16 * u);
                triangle.lineTo(86 * u, 82 * u);
                triangle.lineTo(14 * u, 82 * u);
                triangle.closePath();
                g.fill(triangle);
                g.setColor(new Color(0, 0, 0, 90));
                g.fill(new RoundRectangle2D.Double(46 * u, 36 * u, 8 * u, 24 * u, 4 * u, 4 * u));
                g.fill(new Ellipse2D.Double(45 * u, 66 * u, 10 * u, 10 * u));
            }
            case "flag" -> {
                g.fill(new RoundRectangle2D.Double(28 * u, 16 * u, 5 * u, 70 * u, 3 * u, 3 * u));
                Path2D flag = new Path2D.Double();
                flag.moveTo(33 * u, 20 * u);
                flag.lineTo(76 * u, 32 * u);
                flag.lineTo(33 * u, 48 * u);
                flag.closePath();
                g.fill(flag);
            }
            case "layers" -> {
                for (int i = 0; i < 3; i++) {
                    Path2D layer = new Path2D.Double();
                    double y = 24 + i * 18;
                    layer.moveTo(50 * u, y * u);
                    layer.lineTo(82 * u, (y + 12) * u);
                    layer.lineTo(50 * u, (y + 24) * u);
                    layer.lineTo(18 * u, (y + 12) * u);
                    layer.closePath();
                    g.fill(layer);
                }
            }
            case "globe" -> {
                g.setStroke(new BasicStroke((float) (4 * u), BasicStroke.CAP_ROUND,
                        BasicStroke.JOIN_ROUND));
                g.draw(new Ellipse2D.Double(18 * u, 18 * u, 64 * u, 64 * u));
                g.draw(new Ellipse2D.Double(36 * u, 18 * u, 28 * u, 64 * u));
                g.draw(new Line2D.Double(18 * u, 50 * u, 82 * u, 50 * u));
                g.draw(new Arc2D.Double(18 * u, 30 * u, 64 * u, 40 * u, 0, 180, Arc2D.OPEN));
            }
            case "coins" -> {
                for (int i = 0; i < 3; i++) {
                    double y = (58 - i * 16) * u;
                    g.fill(new Ellipse2D.Double(22 * u, y, 56 * u, 18 * u));
                }
                g.setColor(new Color(0, 0, 0, 55));
                for (int i = 0; i < 3; i++) {
                    double y = (58 - i * 16) * u;
                    g.draw(new Ellipse2D.Double(22 * u, y, 56 * u, 18 * u));
                }
            }
            case "card" -> {
                g.fill(new RoundRectangle2D.Double(14 * u, 28 * u, 72 * u, 44 * u, 8 * u, 8 * u));
                g.setColor(new Color(0, 0, 0, 65));
                g.fill(new RoundRectangle2D.Double(14 * u, 38 * u, 72 * u, 8 * u, 2 * u, 2 * u));
                g.fill(new RoundRectangle2D.Double(24 * u, 56 * u, 20 * u, 8 * u, 3 * u, 3 * u));
            }
            case "map" -> {
                g.setStroke(new BasicStroke((float) (5 * u), BasicStroke.CAP_ROUND,
                        BasicStroke.JOIN_ROUND));
                Path2D map = new Path2D.Double();
                map.moveTo(16 * u, 70 * u);
                map.lineTo(36 * u, 44 * u);
                map.lineTo(54 * u, 60 * u);
                map.lineTo(80 * u, 26 * u);
                g.draw(map);
                g.fill(new Ellipse2D.Double(31 * u, 39 * u, 10 * u, 10 * u));
                g.fill(new Ellipse2D.Double(75 * u, 21 * u, 10 * u, 10 * u));
            }
            case "book" -> {
                g.fill(new RoundRectangle2D.Double(16 * u, 18 * u, 32 * u, 64 * u, 5 * u, 5 * u));
                g.fill(new RoundRectangle2D.Double(52 * u, 18 * u, 32 * u, 64 * u, 5 * u, 5 * u));
                g.setColor(new Color(0, 0, 0, 60));
                g.fillRect((int) (47 * u), (int) (18 * u), (int) (6 * u), (int) (64 * u));
            }
            case "spark" -> {
                Path2D star = new Path2D.Double();
                star.moveTo(50 * u, 12 * u);
                star.lineTo(58 * u, 42 * u);
                star.lineTo(88 * u, 50 * u);
                star.lineTo(58 * u, 58 * u);
                star.lineTo(50 * u, 88 * u);
                star.lineTo(42 * u, 58 * u);
                star.lineTo(12 * u, 50 * u);
                star.lineTo(42 * u, 42 * u);
                star.closePath();
                g.fill(star);
            }
            default -> {
                g.fill(new Ellipse2D.Double(24 * u, 24 * u, 52 * u, 52 * u));
            }
        }
    }

    private static boolean contains(String text, String... keywords) {
        for (String keyword : keywords) {
            if (text.contains(keyword)) {
                return true;
            }
        }
        return false;
    }

    private static byte[] toPng(BufferedImage image) {
        try (ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            ImageIO.write(image, "png", out);
            return out.toByteArray();
        } catch (Exception error) {
            throw new IllegalStateException("Unable to render PPT image: " + error.getMessage(),
                    error);
        }
    }
}
