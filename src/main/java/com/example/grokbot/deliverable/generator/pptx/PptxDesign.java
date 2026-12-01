package com.example.grokbot.deliverable.generator.pptx;

import java.util.Arrays;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Presentation design options for the PPTX renderer.
 *
 * <p>Options can arrive from three places, in increasing precedence:
 *
 * <ol>
 *   <li>Template/theme defaults.</li>
 *   <li>A YAML-like front matter block at the top of the deck Markdown
 *       ({@code template}, {@code theme}, {@code accent}, {@code icons}, {@code illustrations},
 *       {@code coverImage}). This lets a model or a skill choose the visual style.</li>
 *   <li>Request metadata ({@code pptTemplate}, {@code pptTheme}, {@code pptAccent},
 *       {@code pptIcons}, {@code pptIllustrations}, {@code pptAssets}). Metadata wins, so an API
 *       caller can override the model's choice.</li>
 * </ol>
 *
 * <p>{@code pptAssets} is the integration seam for third-party MCP servers or skills: an external
 * tool can generate/fetch a PNG and pass it as a data URI or base64 string keyed by {@code cover},
 * {@code closing}, an icon name, or a slide title. The renderer never performs network access, so
 * untrusted remote URLs can never be fetched during rendering.
 */
public record PptxDesign(PptTemplate template, PptTheme theme, boolean icons,
        boolean illustrations, Map<String, Asset> assets) {

    public static final int MAX_ASSET_BYTES = 8 * 1024 * 1024;

    public PptxDesign {
        template = template == null ? PptTemplate.AURORA : template;
        theme = theme == null ? PptTheme.of(template.defaultTheme()) : theme;
        assets = assets == null ? Map.of() : Map.copyOf(assets);
    }

    /** One binary image supplied through request metadata. */
    public record Asset(String key, byte[] bytes, String extension) {
        public Asset {
            key = key == null ? "asset" : key.trim().toLowerCase(Locale.ROOT);
            bytes = bytes == null ? new byte[0] : bytes.clone();
            extension = extension == null ? "png" : extension.toLowerCase(Locale.ROOT);
        }

        public boolean valid() {
            return bytes.length > 0;
        }
    }

    /** The design plus the deck Markdown with the front matter block removed. */
    public record Parsed(PptxDesign design, String body) {
    }

    public static PptxDesign defaults(String accent) {
        PptTemplate template = PptTemplate.AURORA;
        return new PptxDesign(template, PptTheme.resolve(null, accent, template.defaultTheme()),
                true, true, Map.of());
    }

    /** Parse front matter + request metadata and return the effective design and clean deck body. */
    public static Parsed parse(String source, Map<String, Object> metadata, String fallbackAccent) {
        Map<String, Object> safeMetadata = metadata == null ? Map.of() : metadata;
        Map<String, Object> ppt = nested(safeMetadata);
        FrontMatter front = splitFrontMatter(source);

        String templateValue = first(ppt, "template", "pptTemplate", "pptxTemplate")
                .or(() -> first(safeMetadata, "pptTemplate", "pptxTemplate", "template"))
                .orElse(front.value("template"));
        PptTemplate template = PptTemplate.from(templateValue);
        String themeValue = first(ppt, "theme", "pptTheme", "pptxTheme")
                .or(() -> first(safeMetadata, "pptTheme", "pptxTheme", "theme"))
                .orElse(front.value("theme"));
        String accentValue = first(ppt, "accent", "pptAccent", "accentColor", "uiColor")
                .or(() -> first(safeMetadata, "pptAccent", "accentColor", "uiColor"))
                .orElse(front.value("accent"));
        String effectiveAccent = accentValue == null || accentValue.isBlank()
                ? fallbackAccent : accentValue;
        PptTheme theme = PptTheme.resolve(themeValue, effectiveAccent, template.defaultTheme());
        boolean icons = boolValue(ppt, "icons", "pptIcons")
                .or(() -> boolValue(safeMetadata, "pptIcons"))
                .orElseGet(() -> parseBoolean(front.value("icons"), true));
        boolean illustrations = boolValue(ppt, "illustrations", "pptIllustrations")
                .or(() -> boolValue(safeMetadata, "pptIllustrations"))
                .orElseGet(() -> parseBoolean(front.value("illustrations"), true));
        Map<String, Asset> assets = new LinkedHashMap<>();
        assets.putAll(assets(first(safeMetadata, "pptAssets").orElse(null)));
        assets.putAll(assets(first(ppt, "assets", "pptAssets").orElse(null)));
        String coverImage = front.value("coverImage");
        if (coverImage != null && !coverImage.isBlank()) {
            Asset asset = parseAsset("cover", coverImage);
            if (asset != null) {
                assets.put("cover", asset);
            }
        }
        PptxDesign design = new PptxDesign(template, theme, icons, illustrations, assets);
        return new Parsed(design, front.body());
    }

    /** Find an image for a cover/closing/slide title; longest matching key wins. */
    public Asset assetFor(String key, String title) {
        if (assets.isEmpty()) {
            return null;
        }
        String normalized = key == null ? "" : key.toLowerCase(Locale.ROOT);
        Asset exact = assets.get(normalized);
        if (exact != null) {
            return exact;
        }
        String slideTitle = title == null ? "" : title.toLowerCase(Locale.ROOT);
        Asset best = null;
        int bestLength = 0;
        for (Map.Entry<String, Asset> entry : assets.entrySet()) {
            String candidate = entry.getKey();
            if (candidate.isBlank()) {
                continue;
            }
            if (slideTitle.contains(candidate) && candidate.length() > bestLength) {
                best = entry.getValue();
                bestLength = candidate.length();
            }
        }
        return best;
    }

    public record FrontMatter(Map<String, String> values, String body) {
        public String value(String key) {
            return key == null ? null : values.get(key.toLowerCase(Locale.ROOT));
        }
    }

    private static FrontMatter splitFrontMatter(String source) {
        String text = source == null ? "" : source.replace("\r\n", "\n").replace('\r', '\n');
        if (!text.stripLeading().startsWith("---")) {
            return new FrontMatter(Map.of(), text);
        }
        String[] lines = text.split("\n", -1);
        int start = 0;
        while (start < lines.length && lines[start].isBlank()) {
            start++;
        }
        if (start >= lines.length || !lines[start].strip().equals("---")) {
            return new FrontMatter(Map.of(), text);
        }
        int end = -1;
        int limit = Math.min(lines.length, start + 30);
        for (int i = start + 1; i < limit; i++) {
            if (lines[i].strip().equals("---")) {
                end = i;
                break;
            }
        }
        if (end < 0) {
            return new FrontMatter(Map.of(), text);
        }
        Map<String, String> values = new LinkedHashMap<>();
        for (int i = start + 1; i < end; i++) {
            String line = lines[i].strip();
            int colon = line.indexOf(':');
            if (colon <= 0) {
                continue;
            }
            String key = line.substring(0, colon).strip().toLowerCase(Locale.ROOT);
            String value = line.substring(colon + 1).strip();
            if (value.startsWith("\"") && value.endsWith("\"") && value.length() >= 2) {
                value = value.substring(1, value.length() - 1);
            }
            values.put(key, value);
        }
        boolean known = values.keySet().stream().anyMatch(key -> List.of("template", "theme",
                "accent", "icons", "illustrations", "coverimage", "coverimageurl").contains(key));
        if (!known) {
            return new FrontMatter(Map.of(), text);
        }
        String body = String.join("\n", Arrays.asList(lines).subList(end + 1, lines.length))
                .strip();
        return new FrontMatter(Map.copyOf(values), body);
    }

    private static Map<String, Object> nested(Map<String, Object> metadata) {
        Object value = metadata.get("ppt");
        if (value instanceof Map<?, ?> map) {
            Map<String, Object> nested = new LinkedHashMap<>();
            map.forEach((key, item) -> {
                if (key != null) {
                    nested.put(String.valueOf(key), item);
                }
            });
            return nested;
        }
        return Map.of();
    }

    private static java.util.Optional<String> first(Map<String, Object> source, String... keys) {
        for (String key : keys) {
            Object value = source.get(key);
            if (value != null && !String.valueOf(value).isBlank()) {
                return java.util.Optional.of(String.valueOf(value));
            }
        }
        return java.util.Optional.empty();
    }

    private static java.util.Optional<Boolean> boolValue(Map<String, Object> source,
            String... keys) {
        for (String key : keys) {
            Object value = source.get(key);
            if (value != null) {
                return java.util.Optional.of(parseBoolean(String.valueOf(value), true));
            }
        }
        return java.util.Optional.empty();
    }

    private static boolean parseBoolean(String value, boolean fallback) {
        if (value == null || value.isBlank()) {
            return fallback;
        }
        String normalized = value.trim().toLowerCase(Locale.ROOT);
        return switch (normalized) {
            case "true", "1", "yes", "on", "enable", "enabled" -> true;
            case "false", "0", "no", "off", "disable", "disabled" -> false;
            default -> fallback;
        };
    }

    private static Map<String, Asset> assets(Object raw) {
        Map<String, Asset> assets = new LinkedHashMap<>();
        if (raw instanceof Map<?, ?> map) {
            map.forEach((key, value) -> {
                if (key == null) {
                    return;
                }
                Asset asset = value instanceof Map<?, ?> nested
                        ? parseAsset(String.valueOf(key), nested)
                        : parseAsset(String.valueOf(key), value);
                if (asset != null && asset.valid()) {
                    assets.put(asset.key(), asset);
                }
            });
        }
        return assets;
    }

    private static Asset parseAsset(String key, Object value) {
        if (value == null) {
            return null;
        }
        if (value instanceof Map<?, ?> map) {
            Object data = map.get("data") != null ? map.get("data")
                    : map.get("base64") != null ? map.get("base64") : map.get("content");
            Object mime = map.get("mimeType") != null ? map.get("mimeType") : map.get("type");
            return parseAsset(key, data == null ? null : String.valueOf(data),
                    mime == null ? null : String.valueOf(mime));
        }
        return parseAsset(key, String.valueOf(value), null);
    }

    private static Asset parseAsset(String key, String value, String mimeHint) {
        if (value == null || value.isBlank()) {
            return null;
        }
        String text = value.trim();
        String mime = mimeHint;
        String base64 = text;
        int comma = text.indexOf(',');
        if (text.startsWith("data:")) {
            int semicolon = text.indexOf(';');
            if (semicolon > 5) {
                mime = text.substring(5, semicolon);
            }
            if (comma > 0) {
                base64 = text.substring(comma + 1);
            }
        }
        try {
            byte[] bytes = Base64.getDecoder().decode(base64.replaceAll("\\s+", ""));
            if (bytes.length == 0 || bytes.length > MAX_ASSET_BYTES) {
                return null;
            }
            String extension = extension(mime, bytes);
            return new Asset(key, bytes, extension);
        } catch (IllegalArgumentException error) {
            return null;
        }
    }

    private static String extension(String mime, byte[] bytes) {
        String value = mime == null ? "" : mime.toLowerCase(Locale.ROOT);
        if (value.contains("jpeg") || value.contains("jpg")) {
            return "jpg";
        }
        if (value.contains("png")) {
            return "png";
        }
        if (bytes.length > 3 && (bytes[0] & 0xFF) == 0xFF && (bytes[1] & 0xFF) == 0xD8) {
            return "jpg";
        }
        return "png";
    }

    /** Build the legacy deck body prefix used by callers that need to keep the raw Markdown. */
    public String describe() {
        return "template=" + template.id() + ", theme=" + theme.id()
                + ", icons=" + icons + ", illustrations=" + illustrations
                + ", assets=" + assets.size();
    }

}
