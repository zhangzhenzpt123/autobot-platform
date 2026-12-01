package com.example.grokbot.deliverable.quality;

import com.example.grokbot.common.util.JsonUtils;
import com.example.grokbot.deliverable.mermaid.MermaidSyntaxChecker;
import com.fasterxml.jackson.databind.JsonNode;
import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import javax.xml.parsers.DocumentBuilderFactory;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

/**
 * Content and structure quality gate for generated deliverables.
 *
 * <p>{@code DeliverableFormatSupport} answers "is this valid markup?". This checker answers the
 * next question: "is this a usable deliverable?". It reports density, structure and connectivity
 * problems (a two-node mind map, isolated architecture nodes, a deck without speaker notes, an
 * infographic without readable labels) with a short actionable hint, so the repair loop can ask
 * the model for a targeted fix instead of a blind regeneration.
 *
 * <p>Findings are graded: {@code error} means the artifact is structurally wrong and should be
 * repaired before persisting, {@code warn} means it is usable but thin.
 */
public final class DeliverableQualityChecker {

    /** One finding: severity, stable code, human sentence and a repair hint for the model. */
    public record Finding(String severity, String code, String message, String hint) {
        public boolean blocking() {
            return "error".equals(severity);
        }
    }

    /** Aggregated quality report: 0-100 score plus findings. */
    public record Report(int score, List<Finding> findings) {

        public Report {
            findings = findings == null ? List.of() : List.copyOf(findings);
        }

        public boolean hasErrors() {
            return findings.stream().anyMatch(Finding::blocking);
        }

        public long warnings() {
            return findings.stream().filter(finding -> !finding.blocking()).count();
        }

        public String summary() {
            if (findings.isEmpty()) {
                return "quality " + score + "/100, no findings";
            }
            return "quality " + score + "/100, " + findings.size() + " finding(s): "
                    + findings.get(0).message();
        }

        /** Findings formatted for the repair prompt, most severe first. */
        public List<String> hints(int limit) {
            return findings.stream()
                    .sorted((left, right) -> Boolean.compare(right.blocking(), left.blocking()))
                    .limit(Math.max(1, limit))
                    .map(finding -> "[" + finding.severity() + "] " + finding.message()
                            + " -> " + finding.hint())
                    .toList();
        }
    }

    private static final int MIN_MINDMAP_TOPICS = 8;
    private static final int MIN_MINDMAP_DEPTH = 3;
    private static final int MIN_MINDMAP_BRANCHES = 3;
    private static final int MAX_TOPIC_TITLE = 32;
    private static final int MIN_ARCHITECTURE_NODES = 4;
    private static final int MIN_MERMAID_NODES = 3;
    private static final int MIN_DRAWIO_VERTICES = 3;
    private static final int MIN_SLIDES = 3;
    private static final int MAX_BULLETS_PER_SLIDE = 7;
    private static final int MIN_TEXT_CHARS = 200;
    private static final int MIN_SVG_TEXTS = 2;
    private static final int MAX_SVG_TEXT = 80;
    private static final int MIN_EXCALIDRAW_ELEMENTS = 5;
    private static final int MIN_OPEN_DESIGN_ELEMENTS = 5;

    private static final Pattern IMG_TAG = Pattern.compile("(?is)<img\\b[^>]*>");
    private static final Pattern ALT_ATTR = Pattern.compile("(?is)\\balt\\s*=");
    private static final Pattern TAG = Pattern.compile("(?s)<[^>]+>");
    private static final Pattern SVG_TEXT = Pattern.compile("(?is)<text\\b[^>]*>(.*?)</text>");
    private static final Pattern VIEW_BOX = Pattern.compile("(?is)viewBox\\s*=\\s*\"[^\"]*\"");

    private DeliverableQualityChecker() {
    }

    /** Inspect rendered deliverable content (and its artifact metadata) for usability issues. */
    public static Report inspect(String format, String content, Map<String, Object> metadata) {
        String normalized = format == null ? "" : format.trim().toLowerCase(Locale.ROOT);
        String text = content == null ? "" : content;
        if (text.isBlank()) {
            return new Report(0, List.of(error("empty", "Deliverable content is empty",
                    "Generate a non-empty document")));
        }
        List<Finding> findings = switch (normalized) {
            case "markdown" -> checkMarkdown(text);
            case "html" -> checkHtml(text);
            case "mindmap" -> checkMindmap(text);
            case "architecture" -> checkArchitecture(text);
            case "drawio" -> checkDrawio(text);
            case "mermaid" -> checkMermaid(text);
            case "svg" -> checkSvg(text);
            case "excalidraw" -> checkExcalidraw(text);
            case "open-design" -> checkOpenDesign(text);
            case "pptx" -> checkPptx(text, metadata);
            default -> List.of();
        };
        return report(findings);
    }

    // ------------------------------------------------------------------
    // Markdown / HTML
    // ------------------------------------------------------------------

    private static List<Finding> checkMarkdown(String text) {
        List<Finding> findings = new ArrayList<>();
        int h1 = 0;
        int lastLevel = 0;
        boolean headingJump = false;
        for (String line : text.split("\\n", -1)) {
            Matcher matcher = Pattern.compile("^(#{1,6})\\s+").matcher(line);
            if (!matcher.find()) {
                continue;
            }
            int level = matcher.group(1).length();
            if (level == 1) {
                h1++;
            }
            if (lastLevel > 0 && level > lastLevel + 1) {
                headingJump = true;
            }
            lastLevel = level;
        }
        if (h1 == 0) {
            findings.add(warn("markdown-missing-title", "Markdown has no level-1 title",
                    "Start with '# Title' summarising the document"));
        } else if (h1 > 1) {
            findings.add(warn("markdown-multiple-titles", "Markdown has " + h1
                    + " level-1 titles", "Keep exactly one '# Title' and demote the rest to '##'"));
        }
        if (headingJump) {
            findings.add(warn("markdown-heading-jump", "Heading levels jump by more than one",
                    "Use consecutive levels: #, ##, ###"));
        }
        if (plainLength(text) < MIN_TEXT_CHARS) {
            findings.add(warn("markdown-thin", "Markdown content is short ("
                    + plainLength(text) + " chars)", "Expand each section to at least 2-3 sentences"));
        }
        long bullets = text.lines().filter(line -> line.strip().startsWith("- ")
                || line.strip().startsWith("* ")).count();
        if (bullets == 0) {
            findings.add(warn("markdown-no-bullets", "Markdown has no bullet lists",
                    "Turn key points into '- item' bullets"));
        }
        return findings;
    }

    private static List<Finding> checkHtml(String text) {
        List<Finding> findings = new ArrayList<>();
        String lower = text.toLowerCase(Locale.ROOT);
        if (!lower.contains("<h1")) {
            findings.add(warn("html-missing-h1", "HTML has no <h1> heading",
                    "Add a single <h1> with the document title"));
        }
        if (!lower.contains("<title")) {
            findings.add(warn("html-missing-title", "HTML has no <title>",
                    "Add <title> inside <head>"));
        }
        if (lower.contains("<script")) {
            findings.add(warn("html-inline-script", "HTML contains <script>",
                    "Remove scripts: previews are sanitised and scripts are stripped"));
        }
        Matcher images = IMG_TAG.matcher(text);
        int missingAlt = 0;
        while (images.find()) {
            if (!ALT_ATTR.matcher(images.group()).find()) {
                missingAlt++;
            }
        }
        if (missingAlt > 0) {
            findings.add(warn("html-img-missing-alt", missingAlt + " image(s) without alt text",
                    "Add descriptive alt attributes"));
        }
        if (plainLength(TAG.matcher(text).replaceAll(" ")) < MIN_TEXT_CHARS) {
            findings.add(warn("html-thin", "HTML body text is too short",
                    "Add at least 3 sections with 2-4 sentences each"));
        }
        return findings;
    }

    // ------------------------------------------------------------------
    // Structured diagram formats
    // ------------------------------------------------------------------

    private static List<Finding> checkMindmap(String text) {
        JsonNode root;
        try {
            root = JsonUtils.read(text);
        } catch (RuntimeException error) {
            return List.of(error("invalid-json", "Mind map is not valid JSON: "
                    + brief(error.getMessage()), "Return a single valid JSON object"));
        }
        JsonNode topic = root.has("root") ? root.path("root") : root;
        List<String> titles = new ArrayList<>();
        int[] stats = walkTopic(topic, 1, titles);
        int topics = stats[0];
        int depth = stats[1];
        int branches = topic.path("children").isArray() ? topic.path("children").size() : 0;
        List<Finding> findings = new ArrayList<>();
        if (topics < MIN_MINDMAP_TOPICS) {
            findings.add(warn("mindmap-too-small", "Mind map has only " + topics
                    + " topics", "Expand to at least " + MIN_MINDMAP_TOPICS
                    + " topics with 5-7 branches and 3-5 children each"));
        }
        if (depth < MIN_MINDMAP_DEPTH) {
            findings.add(warn("mindmap-too-shallow", "Mind map depth is " + depth,
                    "Add a third level: branch -> sub-topic -> detail"));
        }
        if (branches < MIN_MINDMAP_BRANCHES) {
            findings.add(warn("mindmap-few-branches", "Mind map has " + branches
                    + " top-level branches", "Use at least " + MIN_MINDMAP_BRANCHES
                    + " top-level branches"));
        }
        long longTitles = titles.stream().filter(title -> title.length() > MAX_TOPIC_TITLE).count();
        if (longTitles > 0) {
            findings.add(warn("mindmap-long-titles", longTitles
                    + " topic title(s) longer than " + MAX_TOPIC_TITLE + " characters",
                    "Shorten titles to keyword phrases under " + MAX_TOPIC_TITLE + " characters"));
        }
        Set<String> unique = new LinkedHashSet<>(titles);
        if (unique.size() < titles.size()) {
            findings.add(warn("mindmap-duplicate-topics", "Mind map has duplicate topic titles",
                    "Make every topic title distinct"));
        }
        return findings;
    }

    private static int[] walkTopic(JsonNode topic, int depth, List<String> titles) {
        String title = topic.path("title").asText("").strip();
        if (!title.isEmpty()) {
            titles.add(title);
        }
        int topics = title.isEmpty() ? 0 : 1;
        int maxDepth = depth;
        JsonNode children = topic.path("children");
        for (JsonNode child : children) {
            int[] childStats = walkTopic(child, depth + 1, titles);
            topics += childStats[0];
            maxDepth = Math.max(maxDepth, childStats[1]);
        }
        return new int[] {topics, maxDepth};
    }

    private static List<Finding> checkArchitecture(String text) {
        JsonNode root;
        try {
            root = JsonUtils.read(text);
        } catch (RuntimeException error) {
            return List.of(error("invalid-json", "Architecture JSON is invalid: "
                    + brief(error.getMessage()), "Return a single valid JSON object"));
        }
        List<Finding> findings = new ArrayList<>();
        Set<String> groupIds = new LinkedHashSet<>();
        for (JsonNode group : root.path("groups")) {
            groupIds.add(group.path("id").asText(""));
        }
        Map<String, Integer> degrees = new LinkedHashMap<>();
        Set<String> nodeIds = new LinkedHashSet<>();
        int duplicates = 0;
        int unknownGroups = 0;
        for (JsonNode node : root.path("nodes")) {
            String id = node.path("id").asText("");
            if (id.isBlank()) {
                continue;
            }
            if (!nodeIds.add(id)) {
                duplicates++;
            }
            degrees.putIfAbsent(id, 0);
            String group = node.path("group").asText("");
            if (!group.isBlank() && !groupIds.contains(group)) {
                unknownGroups++;
            }
        }
        if (unknownGroups > 0) {
            findings.add(error("architecture-unknown-group", unknownGroups
                    + " node(s) reference a group that is not declared",
                    "Use a group id declared in groups[] or leave group empty"));
        }
        if (duplicates > 0) {
            findings.add(error("architecture-duplicate-node", duplicates
                    + " duplicate node id(s)", "Give every node a unique id"));
        }
        int dangling = 0;
        for (JsonNode edge : root.path("edges")) {
            String from = edge.path("from").asText("");
            String to = edge.path("to").asText("");
            if (!nodeIds.contains(from) || !nodeIds.contains(to)) {
                dangling++;
                continue;
            }
            degrees.merge(from, 1, Integer::sum);
            degrees.merge(to, 1, Integer::sum);
        }
        if (dangling > 0) {
            findings.add(error("architecture-dangling-edge", dangling
                    + " edge(s) point to nodes that do not exist",
                    "Every edge from/to must reference a declared node id"));
        }
        int nodes = nodeIds.size();
        if (nodes < MIN_ARCHITECTURE_NODES) {
            findings.add(warn("architecture-thin", "Architecture has only " + nodes
                    + " nodes", "Describe at least " + MIN_ARCHITECTURE_NODES
                    + " components across 3+ zones"));
        }
        long isolated = degrees.values().stream().filter(degree -> degree == 0).count();
        if (isolated > 0) {
            findings.add(warn("architecture-isolated-nodes", isolated
                    + " node(s) have no connections", "Connect every component to at least one edge"));
        }
        return findings;
    }

    private static List<Finding> checkDrawio(String text) {
        List<Element> cells;
        try {
            cells = mxCells(text);
        } catch (RuntimeException error) {
            return List.of(error("invalid-xml", "draw.io XML is invalid: "
                    + brief(error.getMessage()), "Return a single valid <mxfile> document"));
        }
        List<Finding> findings = new ArrayList<>();
        Map<String, Boolean> vertexIds = new LinkedHashMap<>();
        List<Element> edges = new ArrayList<>();
        for (Element cell : cells) {
            if ("1".equals(cell.getAttribute("vertex"))) {
                vertexIds.put(cell.getAttribute("id"), true);
            } else if ("1".equals(cell.getAttribute("edge"))) {
                edges.add(cell);
            }
        }
        if (vertexIds.isEmpty()) {
            findings.add(error("drawio-no-vertices", "draw.io diagram has no shapes",
                    "Add at least 3 mxCell vertices with labels"));
        } else {
            long unlabeled = vertexIds.keySet().stream()
                    .filter(id -> cells.stream().anyMatch(cell -> cell.getAttribute("id").equals(id)
                            && cell.getAttribute("value").isBlank()))
                    .count();
            if (unlabeled > 0 && vertexIds.size() > 1) {
                findings.add(warn("drawio-unlabeled-shapes", unlabeled
                        + " shape(s) have no label", "Give every shape a short label"));
            }
            if (vertexIds.size() < MIN_DRAWIO_VERTICES) {
                findings.add(warn("drawio-thin", "draw.io diagram has only "
                        + vertexIds.size() + " shape(s)", "Add at least " + MIN_DRAWIO_VERTICES
                        + " shapes with meaningful connections"));
            }
            Set<String> connected = new LinkedHashSet<>();
            int dangling = 0;
            for (Element edge : edges) {
                String source = edge.getAttribute("source");
                String target = edge.getAttribute("target");
                if (!source.isEmpty() && !vertexIds.containsKey(source)) {
                    dangling++;
                }
                if (!target.isEmpty() && !vertexIds.containsKey(target)) {
                    dangling++;
                }
                connected.add(source);
                connected.add(target);
            }
            if (dangling > 0) {
                findings.add(error("drawio-dangling-edge", dangling
                        + " edge endpoint(s) reference missing shapes",
                        "Every edge source/target must reference an existing vertex id"));
            }
            long isolated = vertexIds.keySet().stream()
                    .filter(id -> !connected.contains(id)).count();
            if (isolated > 0) {
                findings.add(warn("drawio-isolated-shapes", isolated
                        + " shape(s) are not connected", "Connect shapes with edges"));
            }
        }
        return findings;
    }

    private static List<Finding> checkMermaid(String text) {
        MermaidSyntaxChecker.Result result = MermaidSyntaxChecker.check(text);
        List<Finding> findings = new ArrayList<>();
        for (MermaidSyntaxChecker.Issue issue : result.issues()) {
            findings.add(new Finding("error", "mermaid-" + issue.code(),
                    "Line " + issue.line() + ": " + issue.message(), issue.hint()));
            if (findings.size() >= 4) {
                break;
            }
        }
        int nodes = number(result.metrics().get("nodes"));
        if (findings.isEmpty() && nodes > 0 && nodes < MIN_MERMAID_NODES) {
            findings.add(warn("mermaid-thin", "Mermaid diagram has only " + nodes
                    + " node(s)", "Model at least " + MIN_MERMAID_NODES
                    + " nodes/participants with real flow"));
        }
        return findings;
    }

    private static List<Finding> checkSvg(String text) {
        List<Finding> findings = new ArrayList<>();
        if (!text.toLowerCase(Locale.ROOT).contains("<svg")) {
            findings.add(error("svg-missing-root", "SVG has no <svg> root",
                    "Wrap content in <svg xmlns=... viewBox=...>"));
            return findings;
        }
        if (!VIEW_BOX.matcher(text).find()) {
            findings.add(warn("svg-missing-viewbox", "SVG has no viewBox",
                    "Add viewBox=\"0 0 1200 800\" so it scales"));
        }
        String lower = text.toLowerCase(Locale.ROOT);
        if (lower.contains("<script") || lower.contains("foreignobject")) {
            findings.add(warn("svg-unsafe", "SVG contains script or foreignObject",
                    "Remove scripts and foreignObject; previews strip them"));
        }
        Matcher texts = SVG_TEXT.matcher(text);
        int count = 0;
        int longest = 0;
        while (texts.find()) {
            count++;
            longest = Math.max(longest, texts.group(1).replaceAll("<[^>]+>", "").strip().length());
        }
        if (count < MIN_SVG_TEXTS) {
            findings.add(warn("svg-few-labels", "SVG has only " + count + " text label(s)",
                    "Add titles and labels for at least " + MIN_SVG_TEXTS + " elements"));
        }
        if (longest > MAX_SVG_TEXT) {
            findings.add(warn("svg-long-text", "SVG has a text label of " + longest
                    + " characters", "Keep labels under " + MAX_SVG_TEXT
                    + " characters or split them into lines"));
        }
        return findings;
    }

    private static List<Finding> checkExcalidraw(String text) {
        JsonNode root;
        try {
            root = JsonUtils.read(text);
        } catch (RuntimeException error) {
            return List.of(error("invalid-json", "Excalidraw JSON is invalid: "
                    + brief(error.getMessage()), "Return a single valid JSON object"));
        }
        JsonNode elements = root.path("elements");
        List<Finding> findings = new ArrayList<>();
        int count = elements.isArray() ? elements.size() : 0;
        if (count < MIN_EXCALIDRAW_ELEMENTS) {
            findings.add(warn("excalidraw-thin", "Whiteboard has only " + count
                    + " element(s)", "Add at least " + MIN_EXCALIDRAW_ELEMENTS
                    + " shapes with labels and connectors"));
        }
        boolean hasText = elements.isArray() && elements.findValues("type").stream()
                .anyMatch(node -> "text".equals(node.asText()));
        if (count > 0 && !hasText) {
            findings.add(warn("excalidraw-no-text", "Whiteboard has no text elements",
                    "Label the main shapes and add a title"));
        }
        return findings;
    }

    private static List<Finding> checkOpenDesign(String text) {
        JsonNode root;
        try {
            root = JsonUtils.read(text);
        } catch (RuntimeException error) {
            return List.of(error("invalid-json", "Open Design JSON is invalid: "
                    + brief(error.getMessage()), "Return a single valid JSON object"));
        }
        JsonNode elements = root.path("elements");
        int count = elements.isArray() ? elements.size() : 0;
        if (count < MIN_OPEN_DESIGN_ELEMENTS) {
            return List.of(warn("open-design-thin", "Design has only " + count
                    + " element(s)", "Compose a realistic screen: nav, hero, cards, CTA"));
        }
        return List.of();
    }

    // ------------------------------------------------------------------
    // PPTX
    // ------------------------------------------------------------------

    private static List<Finding> checkPptx(String text, Map<String, Object> metadata) {
        List<Finding> findings = new ArrayList<>();
        Object slidesValue = metadata == null ? null : metadata.get("slides");
        List<?> slides = slidesValue instanceof List<?> list ? list : null;
        int count = slides == null ? 0 : slides.size();
        if (count == 0) {
            int outlineSlides = 1 + (int) text.lines().filter(line -> line.strip().matches("^---+$")).count();
            if (outlineSlides < MIN_SLIDES) {
                findings.add(warn("pptx-thin", "Deck has only " + outlineSlides + " slide(s)",
                        "Produce at least " + MIN_SLIDES
                                + " slides: cover, agenda, 2-3 content slides, closing"));
            }
            return findings;
        }
        if (count < MIN_SLIDES) {
            findings.add(warn("pptx-thin", "Deck has only " + count + " slides",
                    "Produce at least " + MIN_SLIDES
                            + " slides: cover, agenda, content chapters, closing"));
        }
        int crowded = 0;
        int withoutNotes = 0;
        for (Object item : slides) {
            if (!(item instanceof Map<?, ?> slide)) {
                continue;
            }
            Object bullets = slide.get("bullets");
            if (bullets instanceof List<?> list && list.size() > MAX_BULLETS_PER_SLIDE) {
                crowded++;
            }
            Object notes = slide.get("notes");
            if (notes == null || String.valueOf(notes).isBlank()) {
                withoutNotes++;
            }
        }
        if (crowded > 0) {
            findings.add(warn("pptx-crowded-slides", crowded + " slide(s) exceed "
                    + MAX_BULLETS_PER_SLIDE + " bullets", "Split dense slides in two"));
        }
        if (withoutNotes > count / 2) {
            findings.add(warn("pptx-missing-notes", withoutNotes + " of " + count
                    + " slides have no speaker notes", "Add '> notes' lines for presenter context"));
        }
        return findings;
    }

    // ------------------------------------------------------------------
    // Helpers
    // ------------------------------------------------------------------

    private static Report report(List<Finding> findings) {
        int errors = (int) findings.stream().filter(Finding::blocking).count();
        int warnings = findings.size() - errors;
        int score = Math.max(0, 100 - errors * 20 - warnings * 4);
        return new Report(score, findings);
    }

    private static Finding error(String code, String message, String hint) {
        return new Finding("error", code, message, hint);
    }

    private static Finding warn(String code, String message, String hint) {
        return new Finding("warn", code, message, hint);
    }

    private static int plainLength(String text) {
        return text.replaceAll("\\s+", " ").strip().length();
    }

    private static int number(Object value) {
        return value instanceof Number numberValue ? numberValue.intValue() : 0;
    }

    private static String brief(String message) {
        if (message == null) {
            return "unparsable document";
        }
        String flat = message.replaceAll("\\s+", " ").strip();
        return flat.length() <= 120 ? flat : flat.substring(0, 117) + "...";
    }

    private static List<Element> mxCells(String xml) {
        try {
            DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
            factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
            factory.setFeature("http://xml.org/sax/features/external-general-entities", false);
            factory.setFeature("http://xml.org/sax/features/external-parameter-entities", false);
            factory.setXIncludeAware(false);
            factory.setExpandEntityReferences(false);
            Document document = factory.newDocumentBuilder()
                    .parse(new ByteArrayInputStream(xml.getBytes(StandardCharsets.UTF_8)));
            NodeList cells = document.getElementsByTagName("mxCell");
            List<Element> result = new ArrayList<>();
            for (int i = 0; i < cells.getLength(); i++) {
                result.add((Element) cells.item(i));
            }
            return result;
        } catch (Exception error) {
            throw new IllegalArgumentException("Unable to parse draw.io XML", error);
        }
    }
}
