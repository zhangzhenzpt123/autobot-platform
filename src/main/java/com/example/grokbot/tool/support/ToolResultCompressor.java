package com.example.grokbot.tool.support;

import com.example.grokbot.common.util.Texts;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Type aware compression of large tool results before they reach the prompt. Generic head+tail is
 * kept as the last resort; web pages are stripped of markup, and long shell output keeps the
 * beginning, the end and any error/exception lines that usually explain what went wrong.
 */
public final class ToolResultCompressor {

    private static final Pattern SCRIPT_OR_STYLE =
            Pattern.compile("(?is)<(script|style|noscript)[^>]*>.*?</\\1>");
    private static final Pattern HTML_TAG = Pattern.compile("(?s)<[^>]+>");
    private static final Pattern ERROR_LINE = Pattern.compile(
            "(?i).*(error|exception|failed|failure|denied|fatal|panic|traceback|not found|"
                    + "permission denied|错误|失败|异常|拒绝|超时).*");

    private ToolResultCompressor() {
    }

    public static String compress(String toolId, String output, int maxChars) {
        if (output == null || output.length() <= maxChars) {
            return output;
        }
        String tool = toolId == null ? "" : toolId.toLowerCase(Locale.ROOT);
        String normalized = output;
        if (tool.startsWith("http.fetch") || tool.startsWith("browser.extract")
                || tool.startsWith("browser.navigate")) {
            normalized = htmlToText(output);
        }
        if (tool.startsWith("shell.exec")) {
            return shellDigest(normalized, maxChars);
        }
        int tail = Math.max(200, maxChars / 5);
        int head = Math.max(400, maxChars - tail - 60);
        return Texts.headTail(normalized, head, tail);
    }

    /** Removes scripts/styles/tags and collapses whitespace so page chrome cannot eat the budget. */
    static String htmlToText(String html) {
        if (html == null || html.isBlank()) {
            return "";
        }
        String withoutBlocks = SCRIPT_OR_STYLE.matcher(html).replaceAll(" ");
        String withoutTags = HTML_TAG.matcher(withoutBlocks).replaceAll(" ");
        String decoded = withoutTags
                .replace("&nbsp;", " ")
                .replace("&amp;", "&")
                .replace("&lt;", "<")
                .replace("&gt;", ">")
                .replace("&quot;", "\"")
                .replace("&#39;", "'");
        return decoded.replaceAll("[ \\t]+", " ")
                .replaceAll("\\n{3,}", "\n\n")
                .strip();
    }

    /** Head + high-signal error lines + tail, bounded by maxChars. */
    static String shellDigest(String output, int maxChars) {
        StringBuilder keyLines = new StringBuilder();
        int scanned = 0;
        for (String line : output.split("\\R")) {
            if (scanned++ > 4000) {
                break;
            }
            String stripped = line.strip();
            if (stripped.isEmpty() || stripped.length() > 500) {
                continue;
            }
            if (ERROR_LINE.matcher(stripped).matches()) {
                if (keyLines.length() < maxChars / 2) {
                    keyLines.append(stripped).append('\n');
                }
            }
        }
        int head = Math.max(300, maxChars / 3);
        int tail = Math.max(300, maxChars / 3);
        String digest = Texts.headTail(output, head, tail);
        if (!keyLines.isEmpty()) {
            digest = digest + "\n...关键错误行...\n" + keyLines;
        }
        return Texts.headTail(digest, Math.max(400, maxChars * 3 / 4),
                Math.max(200, maxChars / 4 - 60));
    }
}
