package com.example.grokbot.context;

import com.example.grokbot.common.util.JsonUtils;
import com.example.grokbot.common.util.Texts;
import com.fasterxml.jackson.databind.JsonNode;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Media helpers for prompt context: text detection, structure digests and head+tail excerpts.
 * Artifacts are never blindly pasted into the prompt: the model gets a stable outline plus the
 * beginning and the end, which preserves conclusions even for very large deliverable files.
 */
public final class ContextMedia {

    private static final Pattern HTML_HEADING =
            Pattern.compile("(?is)<h([1-6])[^>]*>(.*?)</h\\1>");
    private static final Pattern HTML_TITLE =
            Pattern.compile("(?is)<title[^>]*>(.*?)</title>");
    private static final Pattern MARKDOWN_HEADING =
            Pattern.compile("^#{1,6}\\s+(.+)$");
    private static final Pattern KEY_LINE =
            Pattern.compile("^([-*+]|\\d+[.)]|[A-Z][A-Z0-9 _-]{2,}:).*$");

    private ContextMedia() {
    }

    public static boolean isTextMime(String mimeType) {
        if (mimeType == null) {
            return false;
        }
        String mime = mimeType.toLowerCase(Locale.ROOT);
        return mime.startsWith("text/") || mime.contains("json") || mime.contains("xml")
                || mime.contains("yaml") || mime.contains("markdown") || mime.contains("csv")
                || mime.contains("javascript") || mime.contains("jgraph")
                || mime.contains("drawio") || mime.contains("excalidraw") || mime.contains("mxfile")
                || mime.contains("svg");
    }

    /**
     * Compact structural digest of one deliverable: headings, declared keys, shape and size.
     * Empty for non text content.
     */
    public static String digest(String name, String mimeType, String content, int maxLines) {
        if (Texts.isBlank(content)) {
            return "";
        }
        int limit = Math.max(4, maxLines);
        Set<String> lines = new LinkedHashSet<>();
        String mime = mimeType == null ? "" : mimeType.toLowerCase(Locale.ROOT);
        if (mime.contains("json")) {
            jsonOutline(content, lines, limit);
        } else if (mime.contains("html") || mime.contains("svg")) {
            htmlOutline(content, lines, limit);
        } else {
            textOutline(content, lines, limit);
        }
        if (lines.isEmpty()) {
            return "";
        }
        StringBuilder digest = new StringBuilder();
        int count = 0;
        for (String line : lines) {
            if (count++ >= limit) {
                break;
            }
            digest.append("- ").append(line).append('\n');
        }
        digest.append("- 规模：").append(content.length()).append(" 字符 / ")
                .append(content.split("\\R", -1).length).append(" 行");
        return digest.toString().strip();
    }

    private static void jsonOutline(String content, Set<String> lines, int limit) {
        try {
            JsonNode root = JsonUtils.read(content);
            if (root.isObject()) {
                lines.add("JSON 对象字段：" + join(root.fieldNames(), limit));
            } else if (root.isArray()) {
                lines.add("JSON 数组，元素数：" + root.size());
                if (!root.isEmpty() && root.get(0).isObject()) {
                    lines.add("首个元素字段：" + join(root.get(0).fieldNames(), limit));
                }
            }
        } catch (RuntimeException error) {
            lines.add("JSON 结构无法解析，按文本摘要");
            textOutline(content, lines, limit);
        }
    }

    private static String join(Iterator<String> names, int limit) {
        List<String> values = new ArrayList<>();
        while (names.hasNext() && values.size() < limit) {
            values.add(names.next());
        }
        return String.join(", ", values);
    }

    private static void htmlOutline(String content, Set<String> lines, int limit) {
        Matcher title = HTML_TITLE.matcher(content);
        if (title.find()) {
            lines.add("页面标题：" + clean(title.group(1)));
        }
        Matcher heading = HTML_HEADING.matcher(content);
        while (heading.find() && lines.size() < limit) {
            String text = clean(heading.group(2));
            if (!text.isBlank()) {
                lines.add("H" + heading.group(1) + "：" + Texts.truncate(text, 80));
            }
        }
        if (lines.isEmpty()) {
            textOutline(content, lines, limit);
        }
    }

    private static void textOutline(String content, Set<String> lines, int limit) {
        int scanned = 0;
        for (String raw : content.split("\\R")) {
            if (lines.size() >= limit || scanned++ > 400) {
                break;
            }
            String line = raw.strip();
            if (line.isEmpty()) {
                continue;
            }
            Matcher heading = MARKDOWN_HEADING.matcher(line);
            if (heading.matches()) {
                lines.add("标题：" + Texts.truncate(heading.group(1).strip(), 100));
                continue;
            }
            if (KEY_LINE.matcher(line).matches() && line.length() <= 120) {
                lines.add(Texts.truncate(line, 100));
            }
        }
    }

    private static String clean(String html) {
        return html == null ? "" : html.replaceAll("<[^>]+>", " ")
                .replaceAll("\\s+", " ").strip();
    }

    /** Head + tail excerpt bounded by a token budget. */
    public static String excerpt(String content, int headChars, int tailChars, int maxTokens) {
        if (Texts.isBlank(content)) {
            return "";
        }
        String cropped = Texts.headTail(content, headChars, tailChars);
        return Texts.truncateToTokens(cropped, maxTokens);
    }
}
