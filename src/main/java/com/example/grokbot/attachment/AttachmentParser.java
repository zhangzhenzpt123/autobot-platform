package com.example.grokbot.attachment;

import com.example.grokbot.common.util.Texts;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.Inflater;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import org.springframework.stereotype.Component;

/**
 * Best-effort local attachment parser. It extracts text from plain text, Markdown, CSV, JSON, HTML,
 * DOCX, XLSX, PPTX and simple PDFs, and image dimensions for common image formats. No network or
 * optional native library is required.
 */
@Component
public class AttachmentParser {

    private static final int MAX_TEXT = 200_000;
    private static final int MAX_ZIP_ENTRIES = 512;
    private static final long MAX_ZIP_ENTRY_BYTES = 8L * 1024 * 1024;
    private static final long MAX_ZIP_TOTAL_BYTES = 32L * 1024 * 1024;
    private static final long MAX_INFLATE_BYTES = 16L * 1024 * 1024;
    private final PosParser posParser = new PosParser();
    private static final Pattern XML_TEXT = Pattern.compile("(?s)<(?:w|a):t[^>]*>(.*?)</(?:w|a):t>");
    private static final Pattern PDF_STRING = Pattern.compile("\\((?:\\\\.|[^\\\\)])*\\)");
    private static final Pattern PDF_STREAM = Pattern.compile("(?s)stream\\r?\\n(.*?)endstream");

    public record Parsed(String kind, String text, String summary, Map<String, Object> metadata) {
    }

    public Parsed parse(String name, String mimeType, byte[] bytes) {
        String ext = extension(name);
        String mime = mimeType == null ? "" : mimeType.toLowerCase(Locale.ROOT);
        Map<String, Object> metadata = new LinkedHashMap<>();
        metadata.put("extension", ext);
        metadata.put("sizeBytes", bytes == null ? 0 : bytes.length);
        try {
            if (isImage(mime, ext)) {
                int[] size = imageSize(bytes, mime, ext);
                metadata.put("width", size[0]);
                metadata.put("height", size[1]);
                String summary = "图片 " + size[0] + "×" + size[1] + "（" +
                        (mime.isBlank() ? ext.toUpperCase(Locale.ROOT) : mime) + "）";
                return new Parsed("image", "", summary, metadata);
            }
            if ("docx".equals(ext) || mime.contains("wordprocessingml")) {
                String text = extractDocx(bytes);
                return textResult("document", text, metadata);
            }
            if ("pptx".equals(ext) || mime.contains("presentationml")) {
                String text = extractPptx(bytes);
                return textResult("presentation", text, metadata);
            }
            if ("xlsx".equals(ext) || mime.contains("spreadsheetml")) {
                String text = extractXlsx(bytes);
                return textResult("spreadsheet", text, metadata);
            }
            if ("pos".equals(ext)) {
                PosParser.PosDocument document = posParser.parse(name, bytes);
                metadata.putAll(document.metadata());
                String typeLabel = "sequence".equals(document.type()) ? "时序图"
                        : "mindmap".equals(document.type()) ? "思维导图" : "图示";
                String summary = "POS " + typeLabel + " · " + document.title();
                return new Parsed("pos", Texts.truncate(document.text(), MAX_TEXT),
                        Texts.truncate(summary, 240), metadata);
            }
            if ("pdf".equals(ext) || mime.contains("pdf")) {
                String text = extractPdf(bytes);
                metadata.put("pages", countPages(text));
                return textResult("pdf", text, metadata);
            }
            if (isTextual(mime, ext)) {
                String text = new String(bytes == null ? new byte[0] : bytes, StandardCharsets.UTF_8);
                if ("html".equals(ext) || mime.contains("html")) {
                    metadata.put("html", true);
                }
                String lowerName = name == null ? "" : name.toLowerCase(Locale.ROOT);
                if ("drawio".equals(ext) || mime.contains("jgraph") || mime.contains("drawio")
                        || ("xml".equals(ext) && text.contains("<mxfile"))) {
                    metadata.put("suggestedFormat", "drawio");
                    metadata.put("specialFormat", "drawio");
                } else if ("svg".equals(ext) || mime.contains("svg")) {
                    metadata.put("suggestedFormat", "svg");
                    metadata.put("specialFormat", "svg");
                } else if ("mmd".equals(ext) || "mermaid".equals(ext) || mime.contains("mermaid")) {
                    metadata.put("suggestedFormat", "mermaid");
                    metadata.put("specialFormat", "mermaid");
                } else if (lowerName.contains("open-design") || lowerName.contains("opendesign")
                        || mime.contains("opendesign")) {
                    metadata.put("suggestedFormat", "open-design");
                    metadata.put("specialFormat", "open-design");
                }
                return textResult("text", text, metadata);
            }
            return new Parsed("binary", "",
                    "二进制附件 " + (name == null ? "" : name) + "（" + bytes.length + " bytes）",
                    metadata);
        } catch (RuntimeException error) {
            metadata.put("parseError", error.toString());
            return new Parsed("binary", "", "附件解析失败：" + error.getMessage(), metadata);
        }
    }

    private Parsed textResult(String kind, String text, Map<String, Object> metadata) {
        String safe = text == null ? "" : text;
        String truncated = Texts.truncate(safe, MAX_TEXT);
        metadata.put("chars", truncated.length());
        metadata.put("lines", truncated.isBlank() ? 0 : truncated.split("\n", -1).length);
        String summary = truncated.replaceAll("\s+", " ").strip();
        return new Parsed(kind, truncated, Texts.truncate(summary, 240), metadata);
    }

    private static boolean isTextual(String mime, String ext) {
        return mime.startsWith("text/") || mime.contains("json") || mime.contains("xml")
                || mime.contains("yaml") || mime.contains("csv")
                || List.of("txt", "md", "markdown", "csv", "json", "xml", "yaml", "yml",
                        "html", "htm", "js", "ts", "java", "py", "sql", "log", "ini", "conf",
                        "drawio", "mmd", "mermaid")
                .contains(ext);
    }

    private static boolean isImage(String mime, String ext) {
        return mime.startsWith("image/") || List.of("png", "jpg", "jpeg", "gif", "webp", "bmp")
                .contains(ext);
    }

    private static String extension(String name) {
        if (name == null) {
            return "";
        }
        int dot = name.lastIndexOf('.');
        return dot < 0 ? "" : name.substring(dot + 1).toLowerCase(Locale.ROOT);
    }

    private String extractDocx(byte[] bytes) {
        String xml = zipEntry(bytes, "word/document.xml");
        return xmlText(xml);
    }

    private String extractPptx(byte[] bytes) {
        Map<String, byte[]> entries = zipEntries(bytes);
        StringBuilder text = new StringBuilder();
        entries.entrySet().stream()
                .filter(entry -> entry.getKey().startsWith("ppt/slides/slide")
                        && entry.getKey().endsWith(".xml"))
                .sorted(Map.Entry.comparingByKey())
                .forEach(entry -> {
                    if (!text.isEmpty()) {
                        text.append('\n');
                    }
                    text.append(xmlText(new String(entry.getValue(), StandardCharsets.UTF_8)));
                });
        return text.toString();
    }

    private String extractXlsx(byte[] bytes) {
        Map<String, byte[]> entries = zipEntries(bytes);
        List<String> shared = new ArrayList<>();
        byte[] sharedBytes = entries.get("xl/sharedStrings.xml");
        if (sharedBytes != null) {
            String xml = new String(sharedBytes, StandardCharsets.UTF_8);
            Matcher matcher = Pattern.compile("(?s)<si>(.*?)</si>").matcher(xml);
            while (matcher.find()) {
                shared.add(xmlText(matcher.group(1)).replace('\n', ' ').strip());
            }
        }
        StringBuilder out = new StringBuilder();
        entries.entrySet().stream()
                .filter(entry -> entry.getKey().startsWith("xl/worksheets/sheet")
                        && entry.getKey().endsWith(".xml"))
                .sorted(Map.Entry.comparingByKey())
                .forEach(entry -> {
                    String xml = new String(entry.getValue(), StandardCharsets.UTF_8);
                    Matcher row = Pattern.compile("(?s)<row[^>]*>(.*?)</row>").matcher(xml);
                    while (row.find()) {
                        Matcher cell = Pattern.compile("(?s)<c([^>]*)>(.*?)</c>").matcher(row.group(1));
                        List<String> values = new ArrayList<>();
                        while (cell.find()) {
                            String attrs = cell.group(1);
                            String body = cell.group(2);
                            Matcher value = Pattern.compile("(?s)<v>(.*?)</v>").matcher(body);
                            Matcher inline = Pattern.compile("(?s)<is>(.*?)</is>").matcher(body);
                            String raw = value.find() ? value.group(1)
                                    : inline.find() ? xmlText(inline.group(1)) : "";
                            if (attrs.contains("t=\"s\"") && !raw.isBlank()) {
                                try {
                                    int index = Integer.parseInt(raw.strip());
                                    raw = index >= 0 && index < shared.size() ? shared.get(index) : raw;
                                } catch (NumberFormatException ignored) {
                                    // keep raw
                                }
                            }
                            values.add(raw.strip());
                        }
                        if (!values.isEmpty()) {
                            out.append(String.join("\t", values)).append('\n');
                        }
                    }
                });
        return out.toString();
    }

    private String extractPdf(byte[] bytes) {
        String raw = new String(bytes == null ? new byte[0] : bytes, StandardCharsets.ISO_8859_1);
        StringBuilder text = new StringBuilder();
        Matcher stream = PDF_STREAM.matcher(raw);
        while (stream.find()) {
            byte[] data = stream.group(1).getBytes(StandardCharsets.ISO_8859_1);
            String candidate = new String(data, StandardCharsets.ISO_8859_1);
            if (raw.contains("FlateDecode")) {
                try {
                    candidate = new String(inflate(data), StandardCharsets.ISO_8859_1);
                } catch (RuntimeException ignored) {
                    // use raw stream
                }
            }
            text.append(pdfText(candidate));
        }
        if (text.isEmpty()) {
            text.append(pdfText(raw));
        }
        return text.toString();
    }

    private String pdfText(String content) {
        StringBuilder out = new StringBuilder();
        Matcher matcher = PDF_STRING.matcher(content);
        while (matcher.find()) {
            String value = matcher.group();
            value = value.substring(1, value.length() - 1);
            value = value.replace("\\(", "(").replace("\\)", ")").replace("\\n", " ");
            out.append(value).append(' ');
        }
        return out.append('\n').toString();
    }

    private static byte[] inflate(byte[] data) {
        Inflater inflater = new Inflater();
        inflater.setInput(data);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buffer = new byte[4096];
        try {
            while (!inflater.finished()) {
                int count = inflater.inflate(buffer);
                if (count == 0) {
                    break;
                }
                if ((long) out.size() + count > MAX_INFLATE_BYTES) {
                    throw new IllegalStateException("pdf stream expands beyond the limit");
                }
                out.write(buffer, 0, count);
            }
        } catch (Exception error) {
            throw new IllegalStateException(error);
        } finally {
            inflater.end();
        }
        return out.toByteArray();
    }

    private String xmlText(String xml) {
        if (xml == null) {
            return "";
        }
        String normalized = xml.replaceAll("(?i)</w:p>", "\n").replaceAll("(?i)</a:p>", "\n");
        Matcher matcher = XML_TEXT.matcher(normalized);
        StringBuilder text = new StringBuilder();
        while (matcher.find()) {
            text.append(unescape(matcher.group(1)));
        }
        String value = text.toString().replaceAll("\n{3,}", "\n\n").strip();
        return value.isEmpty() ? unescape(normalized.replaceAll("<[^>]+>", " ")) : value;
    }

    private String unescape(String value) {
        return value.replace("&amp;", "&").replace("&lt;", "<").replace("&gt;", ">")
                .replace("&quot;", "\"").replace("&apos;", "'");
    }

    private String zipEntry(byte[] bytes, String name) {
        Map<String, byte[]> entries = zipEntries(bytes);
        byte[] data = entries.get(name);
        return data == null ? "" : new String(data, StandardCharsets.UTF_8);
    }

    private Map<String, byte[]> zipEntries(byte[] bytes) {
        Map<String, byte[]> entries = new LinkedHashMap<>();
        long totalBytes = 0;
        try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(bytes))) {
            ZipEntry entry;
            byte[] buffer = new byte[8192];
            while ((entry = zip.getNextEntry()) != null) {
                if (entry.isDirectory()) {
                    continue;
                }
                if (entries.size() >= MAX_ZIP_ENTRIES) {
                    throw new IllegalStateException("zip attachment has too many entries");
                }
                long entryBytes = 0;
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                int read;
                while ((read = zip.read(buffer)) > 0) {
                    entryBytes += read;
                    totalBytes += read;
                    if (entryBytes > MAX_ZIP_ENTRY_BYTES || totalBytes > MAX_ZIP_TOTAL_BYTES) {
                        // Zip bomb guard: compressed uploads must not expand unbounded in memory.
                        throw new IllegalStateException("zip attachment expands beyond the limit");
                    }
                    out.write(buffer, 0, read);
                }
                entries.put(entry.getName(), out.toByteArray());
            }
        } catch (Exception error) {
            throw new IllegalStateException("Invalid zip attachment: " + error.getMessage());
        }
        return entries;
    }

    private static int countPages(String text) {
        return text == null || text.isBlank() ? 0 : Math.max(1, text.split("\f", -1).length);
    }

    private static int[] imageSize(byte[] bytes, String mime, String ext) {
        try {
            if (bytes.length > 24 && bytes[0] == (byte) 0x89 && bytes[1] == 'P'
                    && bytes[2] == 'N' && bytes[3] == 'G') {
                return new int[]{readInt(bytes, 16), readInt(bytes, 20)};
            }
            if (bytes.length > 10 && bytes[0] == 'G' && bytes[1] == 'I' && bytes[2] == 'F') {
                return new int[]{readShortLe(bytes, 6), readShortLe(bytes, 8)};
            }
            if (bytes.length > 4 && bytes[0] == (byte) 0xFF && bytes[1] == (byte) 0xD8) {
                for (int i = 2; i + 9 < bytes.length; i++) {
                    if ((bytes[i] & 0xFF) == 0xFF && (bytes[i + 1] & 0xFF) >= 0xC0
                            && (bytes[i + 1] & 0xFF) <= 0xC3) {
                        return new int[]{readShort(bytes, i + 7), readShort(bytes, i + 5)};
                    }
                }
            }
        } catch (RuntimeException ignored) {
            // fall through
        }
        return new int[]{0, 0};
    }

    private static int readInt(byte[] bytes, int offset) {
        return ((bytes[offset] & 0xFF) << 24) | ((bytes[offset + 1] & 0xFF) << 16)
                | ((bytes[offset + 2] & 0xFF) << 8) | (bytes[offset + 3] & 0xFF);
    }

    private static int readShort(byte[] bytes, int offset) {
        return ((bytes[offset] & 0xFF) << 8) | (bytes[offset + 1] & 0xFF);
    }

    private static int readShortLe(byte[] bytes, int offset) {
        return (bytes[offset] & 0xFF) | ((bytes[offset + 1] & 0xFF) << 8);
    }
}