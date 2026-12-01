package com.example.grokbot.deliverable.mermaid;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * A dependency-free Mermaid syntax checker used by the deliverable pipeline.
 *
 * <p>The platform validates generated diagrams before persisting them. Checking only the first
 * line ("does it start with flowchart?") is not enough: real diagrams fail at render time because
 * subgraphs are not closed, labels contain unquoted punctuation, sequence messages miss their
 * colon, or a gantt chart has no tasks. This checker walks the diagram line by line, per diagram
 * type, and reports actionable issues (line, code, hint) so the repair loop can feed them back to
 * the model.
 *
 * <p>It intentionally stays conservative: it only reports constructs that really break the
 * Mermaid parser, never stylistic preferences. Unknown diagram types are accepted with loose
 * checks so new Mermaid releases keep working.
 */
public final class MermaidSyntaxChecker {

    /** One actionable problem found in the source. */
    public record Issue(int line, String code, String message, String hint) {
    }

    /** Check outcome: validity, detected diagram type, issues and simple metrics. */
    public record Result(boolean valid, String diagramType, List<Issue> issues,
            Map<String, Object> metrics) {

        public Result {
            issues = issues == null ? List.of() : List.copyOf(issues);
            metrics = metrics == null ? Map.of() : Map.copyOf(metrics);
        }

        public String summary() {
            if (valid) {
                return "Mermaid " + diagramType + " syntax is valid";
            }
            StringBuilder text = new StringBuilder("Mermaid syntax error: ");
            int limit = Math.min(issues.size(), 3);
            for (int i = 0; i < limit; i++) {
                if (i > 0) {
                    text.append("; ");
                }
                Issue issue = issues.get(i);
                text.append("line ").append(issue.line()).append(": ").append(issue.message());
            }
            if (issues.size() > limit) {
                text.append(" (+").append(issues.size() - limit).append(" more)");
            }
            return text.toString();
        }
    }

    private static final Set<String> LOOSE_TYPES = Set.of(
            "journey", "timeline", "gitgraph", "quadrantchart", "xychart", "xychart-beta",
            "requirementdiagram", "c4context", "c4container", "c4component", "c4dynamic",
            "c4deployment", "sankey-beta", "block-beta", "packet-beta", "architecture-beta",
            "zenuml", "kanban");

    private static final Pattern FLOW_EDGE = Pattern.compile(
            "(<-->|-->>|-->|---|-\\.->|-\\.-|==>|===|--x|--o|~~~)");

    private static final Pattern SEQUENCE_ARROW = Pattern.compile(
            "(->>|-->>|-x|--x|-\\)|--\\)|->|-->)");

    private static final Pattern CLASS_RELATION = Pattern.compile(
            "(<\\|--|\\|>--|\\*--|\\*--|o--|--o|--\\|>|\\.\\.>|\\.\\.\\|>|-->|--\\.|\\.\\.)");

    private static final Pattern ER_RELATION = Pattern.compile(
            "^[A-Za-z0-9_\\u4e00-\\u9fa5-]+\\s+[|o}{.]+[-|o{}.]*\\s+[A-Za-z0-9_\\u4e00-\\u9fa5-]+\\s*:.*$");

    private static final Pattern PIE_SLICE = Pattern.compile("^\".+\"\\s*:\\s*\\d+(\\.\\d+)?\\s*$");

    private static final Pattern TASK_WITH_DATE = Pattern.compile("\\d{4}-\\d{2}-\\d{2}");

    private MermaidSyntaxChecker() {
    }

    /** Check a Mermaid source document. */
    public static Result check(String source) {
        List<Line> lines = normalize(source);
        if (lines.isEmpty()) {
            return invalid("unknown", List.of(new Issue(1, "empty",
                    "Mermaid source is empty", "Start with a diagram header such as 'flowchart TD'")),
                    Map.of());
        }
        int headerIndex = firstMeaningful(lines);
        if (headerIndex < 0) {
            return invalid("unknown", List.of(new Issue(1, "empty",
                    "Mermaid source only contains comments", "Add a diagram header and content")),
                    Map.of());
        }
        Line header = lines.get(headerIndex);
        String type = detectType(header.text());
        if (type == null) {
            return invalid("unknown", List.of(new Issue(header.number(), "unknown-diagram-type",
                    "Unknown Mermaid diagram declaration: " + abbreviate(header.text()),
                    "First line must be flowchart, sequenceDiagram, classDiagram, stateDiagram-v2, "
                            + "erDiagram, gantt, pie, journey, mindmap, timeline or gitGraph")),
                    Map.of());
        }
        List<Line> body = lines.subList(headerIndex + 1, lines.size());
        Map<String, Object> metrics = new LinkedHashMap<>();
        List<Issue> issues = switch (type) {
            case "flowchart" -> checkFlowchart(body, metrics);
            case "sequence" -> checkSequence(body, metrics);
            case "class" -> checkClass(body, metrics);
            case "state" -> checkState(body, metrics);
            case "er" -> checkEr(body, metrics);
            case "gantt" -> checkGantt(body, metrics);
            case "pie" -> checkPie(body, metrics);
            case "mindmap" -> checkLoose(body, metrics, "mindmap");
            default -> checkLoose(body, metrics, type);
        };
        metrics.put("diagramType", type);
        metrics.put("lines", lines.size());
        metrics.put("nodes", metrics.getOrDefault("nodes", 0));
        metrics.put("edges", metrics.getOrDefault("edges", 0));
        boolean valid = issues.stream().noneMatch(issue -> !"warning".equals(issue.code()));
        return new Result(valid, type, issues, metrics);
    }

    // ------------------------------------------------------------------
    // Per-type checks
    // ------------------------------------------------------------------

    private static List<Issue> checkFlowchart(List<Line> body, Map<String, Object> metrics) {
        List<Issue> issues = new ArrayList<>();
        Deque<Line> subgraphs = new ArrayDeque<>();
        Set<String> nodes = new LinkedHashSet<>();
        int edges = 0;
        for (Line raw : body) {
            String text = statement(raw.text());
            if (text.isEmpty()) {
                continue;
            }
            String lower = text.toLowerCase(Locale.ROOT);
            if (lower.startsWith("subgraph")) {
                String title = text.substring("subgraph".length()).strip();
                if (title.isEmpty()) {
                    issues.add(issue(raw, "empty-subgraph", "subgraph has no title",
                            "Use 'subgraph id [Title]' or 'subgraph Title'"));
                }
                subgraphs.push(raw);
                continue;
            }
            if (lower.equals("end")) {
                if (subgraphs.isEmpty()) {
                    issues.add(issue(raw, "unexpected-end", "'end' without an open subgraph",
                            "Remove this 'end' or add a matching 'subgraph'"));
                } else {
                    subgraphs.pop();
                }
                continue;
            }
            if (isFlowchartDirective(lower)) {
                continue;
            }
            if (oddQuoteCount(text)) {
                issues.add(issue(raw, "unbalanced-quote", "Unbalanced double quote in statement",
                        "Close the quote or use single quotes inside labels"));
            }
            if (!bracketsBalanced(text)) {
                issues.add(issue(raw, "unbalanced-brackets",
                        "Unbalanced [], () or {} in statement", "Close every opened bracket"));
            }
            checkLabelPunctuation(raw, text, issues);
            Matcher edgeMatcher = FLOW_EDGE.matcher(text);
            int lineEdges = 0;
            while (edgeMatcher.find()) {
                lineEdges++;
            }
            if (lineEdges > 0) {
                edges += lineEdges;
                collectNodeIds(text, nodes);
            } else {
                if (text.contains("->") && !text.contains("-->")) {
                    issues.add(issue(raw, "invalid-arrow", "Invalid flowchart arrow '->'",
                            "Use '-->' for a solid arrow, '-.->' for dotted, '==>' for thick"));
                }
                String id = nodeId(text);
                if (id != null) {
                    nodes.add(id);
                }
            }
        }
        if (!subgraphs.isEmpty()) {
            Line open = subgraphs.peekLast();
            issues.add(issue(open, "unclosed-subgraph",
                    "subgraph is never closed with 'end'", "Add 'end' after the subgraph content"));
        }
        metrics.put("nodes", nodes.size());
        metrics.put("edges", edges);
        return issues;
    }

    private static boolean isFlowchartDirective(String lower) {
        return lower.startsWith("style ") || lower.startsWith("classdef ")
                || lower.startsWith("class ") || lower.startsWith("linkstyle ")
                || lower.startsWith("click ") || lower.startsWith("direction ")
                || lower.startsWith("acctitle") || lower.startsWith("accdescr")
                || lower.startsWith("title ");
    }

    private static void checkLabelPunctuation(Line raw, String text, List<Issue> issues) {
        int index = 0;
        while ((index = text.indexOf('[', index)) >= 0) {
            int next = index + 1 < text.length() ? text.charAt(index + 1) : 0;
            if (next == '(' || next == '[' || next == '/' || next == '\\') {
                index++;
                continue;
            }
            int end = text.indexOf(']', index);
            if (end < 0) {
                return;
            }
            String label = text.substring(index + 1, end).strip();
            if (!label.startsWith("\"") && (label.contains("(") || label.contains(")"))) {
                issues.add(issue(raw, "unquoted-label-parenthesis",
                        "Node label contains unquoted parentheses: " + abbreviate(label),
                        "Wrap the label in double quotes: id[\"text (detail)\"]"));
            }
            index = end + 1;
        }
    }

    private static List<Issue> checkSequence(List<Line> body, Map<String, Object> metrics) {
        List<Issue> issues = new ArrayList<>();
        Deque<Line> blocks = new ArrayDeque<>();
        Set<String> participants = new LinkedHashSet<>();
        int messages = 0;
        for (Line raw : body) {
            String text = statement(raw.text());
            if (text.isEmpty()) {
                continue;
            }
            String lower = text.toLowerCase(Locale.ROOT);
            if (lower.startsWith("participant ") || lower.startsWith("actor ")) {
                String rest = text.substring(text.indexOf(' ') + 1).strip();
                int as = rest.toLowerCase(Locale.ROOT).indexOf(" as ");
                participants.add(as > 0 ? rest.substring(0, as).strip() : rest);
                continue;
            }
            if (lower.startsWith("create participant ") || lower.startsWith("destroy ")) {
                continue;
            }
            if (lower.startsWith("note ")) {
                if (!text.contains(":")) {
                    issues.add(issue(raw, "missing-note-text",
                            "Note is missing ': text'", "Use 'Note right of A: text'"));
                }
                continue;
            }
            if (isBlockStart(lower)) {
                blocks.push(raw);
                continue;
            }
            if (lower.equals("end")) {
                if (blocks.isEmpty()) {
                    issues.add(issue(raw, "unexpected-end", "'end' without an open block",
                            "Remove this 'end' or open loop/alt/opt first"));
                } else {
                    blocks.pop();
                }
                continue;
            }
            if (isSequenceDirective(lower)) {
                continue;
            }
            if (lower.startsWith("else ") || lower.equals("else") || lower.startsWith("and ")
                    || lower.startsWith("option ") || lower.startsWith("critical ")
                    || lower.startsWith("break ")) {
                continue;
            }
            Matcher arrow = SEQUENCE_ARROW.matcher(text);
            if (arrow.find()) {
                int colon = text.indexOf(':', arrow.end());
                if (colon < 0) {
                    issues.add(issue(raw, "missing-message-text",
                            "Message has no ': text' after the arrow",
                            "Use 'A->>B: message text'"));
                } else {
                    messages++;
                    String left = text.substring(0, arrow.start()).strip();
                    String right = text.substring(arrow.end(), colon).strip();
                    if (left.isEmpty() || right.isEmpty()) {
                        issues.add(issue(raw, "missing-participant",
                                "Message is missing a participant on one side",
                                "Use 'A->>B: text'"));
                    } else {
                        participants.add(firstToken(left));
                        participants.add(firstToken(right));
                    }
                }
                continue;
            }
            issues.add(issue(raw, "unknown-statement",
                    "Unrecognised sequence statement: " + abbreviate(text),
                    "Use participant, A->>B: text, Note, loop/alt/opt blocks"));
        }
        if (!blocks.isEmpty()) {
            Line open = blocks.peekLast();
            issues.add(issue(open, "unclosed-block", "Block is never closed with 'end'",
                    "Add 'end' to close loop/alt/opt/par/rect"));
        }
        metrics.put("participants", participants.size());
        metrics.put("messages", messages);
        metrics.put("nodes", participants.size());
        metrics.put("edges", messages);
        return issues;
    }

    private static boolean isBlockStart(String lower) {
        return lower.startsWith("loop ") || lower.equals("loop")
                || lower.startsWith("alt ") || lower.equals("alt")
                || lower.startsWith("opt ") || lower.equals("opt")
                || lower.startsWith("par ") || lower.equals("par")
                || lower.startsWith("critical ") || lower.equals("critical")
                || lower.startsWith("rect ") || lower.startsWith("box ")
                || lower.startsWith("break ") || lower.equals("break");
    }

    private static boolean isSequenceDirective(String lower) {
        return lower.startsWith("autonumber") || lower.startsWith("title ")
                || lower.startsWith("acctitle") || lower.startsWith("accdescr")
                || lower.startsWith("link ") || lower.startsWith("links ")
                || lower.startsWith("activate ") || lower.startsWith("deactivate ")
                || lower.startsWith("participant ") || lower.startsWith("actor ")
                || lower.startsWith("box ");
    }

    private static List<Issue> checkClass(List<Line> body, Map<String, Object> metrics) {
        List<Issue> issues = new ArrayList<>();
        Deque<Line> blocks = new ArrayDeque<>();
        Set<String> classes = new LinkedHashSet<>();
        int relations = 0;
        for (Line raw : body) {
            String text = statement(raw.text());
            if (text.isEmpty()) {
                continue;
            }
            String lower = text.toLowerCase(Locale.ROOT);
            if (lower.startsWith("class ") || lower.startsWith("namespace ")) {
                if (text.endsWith("{")) {
                    blocks.push(raw);
                }
                classes.add(text.substring(text.indexOf(' ') + 1).replace("{", "").strip());
                continue;
            }
            if (text.equals("}")) {
                if (blocks.isEmpty()) {
                    issues.add(issue(raw, "unexpected-brace", "'}' without an open class block",
                            "Remove this brace or open 'class X {'"));
                } else {
                    blocks.pop();
                }
                continue;
            }
            if (lower.startsWith("note ") || lower.startsWith("direction ")
                    || lower.startsWith("classdef ") || lower.startsWith("style ")
                    || lower.startsWith("cssclass ") || lower.startsWith("callback ")
                    || lower.startsWith("link ")) {
                continue;
            }
            if (text.startsWith("<<") || text.contains(":")) {
                continue;
            }
            Matcher relation = CLASS_RELATION.matcher(text);
            if (relation.find()) {
                String left = text.substring(0, relation.start()).strip();
                String right = text.substring(relation.end()).strip();
                int label = right.indexOf(':');
                if (label >= 0) {
                    right = right.substring(0, label).strip();
                }
                if (left.isEmpty() || right.isEmpty()) {
                    issues.add(issue(raw, "missing-class-participant",
                            "Relation is missing a class on one side",
                            "Use 'A <|-- B : label'"));
                } else {
                    relations++;
                    classes.add(firstToken(left));
                    classes.add(firstToken(right));
                }
            }
        }
        if (!blocks.isEmpty()) {
            issues.add(issue(blocks.peekLast(), "unclosed-class", "Class block is never closed",
                    "Add '}' to close the class body"));
        }
        metrics.put("classes", classes.size());
        metrics.put("nodes", classes.size());
        metrics.put("edges", relations);
        return issues;
    }

    private static List<Issue> checkState(List<Line> body, Map<String, Object> metrics) {
        List<Issue> issues = new ArrayList<>();
        Deque<Line> blocks = new ArrayDeque<>();
        Set<String> states = new LinkedHashSet<>();
        int transitions = 0;
        for (Line raw : body) {
            String text = statement(raw.text());
            if (text.isEmpty()) {
                continue;
            }
            String lower = text.toLowerCase(Locale.ROOT);
            if (lower.startsWith("state ") && text.endsWith("{")) {
                blocks.push(raw);
                states.add(text.substring("state ".length(), text.length() - 1).strip());
                continue;
            }
            if (lower.startsWith("state ")) {
                states.add(text.substring("state ".length()).strip());
                continue;
            }
            if (lower.startsWith("note ")) {
                continue;
            }
            if (lower.equals("end note") || lower.equals("endnote")) {
                continue;
            }
            if (lower.equals("end")) {
                if (blocks.isEmpty()) {
                    issues.add(issue(raw, "unexpected-end", "'end' without an open state block",
                            "Remove this 'end' or open 'state X {'"));
                } else {
                    blocks.pop();
                }
                continue;
            }
            if (text.equals("}")) {
                if (!blocks.isEmpty()) {
                    blocks.pop();
                }
                continue;
            }
            if (lower.startsWith("direction ") || lower.startsWith("classdef ")
                    || lower.startsWith("class ") || lower.startsWith("style ")) {
                continue;
            }
            if (text.contains("-->")) {
                String[] parts = text.split("-->", 2);
                String left = parts[0].strip();
                String right = parts.length > 1 ? parts[1].split(":", 2)[0].strip() : "";
                if (left.isEmpty() || right.isEmpty()) {
                    issues.add(issue(raw, "missing-state", "Transition is missing a state",
                            "Use '[*] --> A' or 'A --> B : event'"));
                } else {
                    transitions++;
                    states.add(left);
                    states.add(right);
                }
            }
        }
        if (!blocks.isEmpty()) {
            issues.add(issue(blocks.peekLast(), "unclosed-state", "State block is never closed",
                    "Add '}' to close 'state X {'"));
        }
        metrics.put("states", states.size());
        metrics.put("nodes", states.size());
        metrics.put("edges", transitions);
        return issues;
    }

    private static List<Issue> checkEr(List<Line> body, Map<String, Object> metrics) {
        List<Issue> issues = new ArrayList<>();
        Deque<Line> blocks = new ArrayDeque<>();
        int relations = 0;
        Set<String> entities = new LinkedHashSet<>();
        for (Line raw : body) {
            String text = statement(raw.text());
            if (text.isEmpty()) {
                continue;
            }
            if (text.endsWith("{")) {
                blocks.push(raw);
                entities.add(text.substring(0, text.length() - 1).strip());
                continue;
            }
            if (text.equals("}")) {
                if (!blocks.isEmpty()) {
                    blocks.pop();
                }
                continue;
            }
            if (!blocks.isEmpty()) {
                continue;
            }
            String lower = text.toLowerCase(Locale.ROOT);
            if (lower.startsWith("direction ") || lower.startsWith("acctitle")
                    || lower.startsWith("accdescr")) {
                continue;
            }
            if (ER_RELATION.matcher(text).matches()) {
                relations++;
                String[] tokens = text.split("\\s+");
                if (tokens.length >= 3) {
                    entities.add(tokens[0]);
                    entities.add(tokens[2]);
                }
            } else {
                issues.add(issue(raw, "invalid-relationship",
                        "Invalid erDiagram relationship: " + abbreviate(text),
                        "Use 'CUSTOMER ||--o{ ORDER : places'"));
            }
        }
        if (!blocks.isEmpty()) {
            issues.add(issue(blocks.peekLast(), "unclosed-entity", "Entity block is never closed",
                    "Add '}' to close the entity attribute block"));
        }
        metrics.put("entities", entities.size());
        metrics.put("nodes", entities.size());
        metrics.put("edges", relations);
        return issues;
    }

    private static List<Issue> checkGantt(List<Line> body, Map<String, Object> metrics) {
        List<Issue> issues = new ArrayList<>();
        int tasks = 0;
        boolean hasDateFormat = false;
        boolean hasDateToken = false;
        for (Line raw : body) {
            String text = statement(raw.text());
            if (text.isEmpty()) {
                continue;
            }
            String lower = text.toLowerCase(Locale.ROOT);
            if (lower.startsWith("dateformat")) {
                hasDateFormat = true;
                continue;
            }
            if (lower.startsWith("axisformat") || lower.startsWith("title")
                    || lower.startsWith("todaymarker") || lower.startsWith("excludes")
                    || lower.startsWith("tickinterval") || lower.startsWith("weekday")
                    || lower.startsWith("includes") || lower.startsWith("section")
                    || lower.startsWith("acctitle") || lower.startsWith("accdescr")) {
                continue;
            }
            if (text.contains(":")) {
                tasks++;
                if (TASK_WITH_DATE.matcher(text).find()) {
                    hasDateToken = true;
                }
            }
        }
        if (tasks == 0) {
            issues.add(new Issue(1, "gantt-missing-tasks", "gantt chart has no tasks",
                    "Add a task line such as 'Design :done, des1, 2026-01-01, 3d'"));
        }
        if (hasDateToken && !hasDateFormat) {
            issues.add(new Issue(1, "gantt-missing-dateformat",
                    "gantt uses ISO dates but has no dateFormat",
                    "Add 'dateFormat YYYY-MM-DD' after 'gantt'"));
        }
        metrics.put("nodes", tasks);
        metrics.put("tasks", tasks);
        return issues;
    }

    private static List<Issue> checkPie(List<Line> body, Map<String, Object> metrics) {
        List<Issue> issues = new ArrayList<>();
        int slices = 0;
        for (Line raw : body) {
            String text = statement(raw.text());
            if (text.isEmpty()) {
                continue;
            }
            String lower = text.toLowerCase(Locale.ROOT);
            if (lower.startsWith("title") || lower.equals("showdata")
                    || lower.startsWith("acctitle") || lower.startsWith("accdescr")) {
                continue;
            }
            if (PIE_SLICE.matcher(text).matches()) {
                slices++;
            } else {
                issues.add(issue(raw, "invalid-pie-slice",
                        "Invalid pie slice: " + abbreviate(text),
                        "Use '\"Label\" : 42'"));
            }
        }
        if (slices == 0) {
            issues.add(new Issue(1, "pie-missing-slices", "pie chart has no slices",
                    "Add at least one '\"Label\" : value' line"));
        }
        metrics.put("nodes", slices);
        metrics.put("slices", slices);
        return issues;
    }

    private static List<Issue> checkLoose(List<Line> body, Map<String, Object> metrics,
            String type) {
        int content = 0;
        for (Line raw : body) {
            if (!statement(raw.text()).isEmpty()) {
                content++;
            }
        }
        List<Issue> issues = new ArrayList<>();
        if (content == 0) {
            issues.add(new Issue(1, "empty-body", type + " diagram has no content",
                    "Add at least one line describing the diagram"));
        }
        metrics.put("nodes", content);
        return issues;
    }

    // ------------------------------------------------------------------
    // Parsing helpers
    // ------------------------------------------------------------------

    private record Line(int number, String text) {
    }

    private static List<Line> normalize(String source) {
        String text = source == null ? "" : source.replace("\r\n", "\n").replace('\r', '\n');
        String[] raw = text.split("\n", -1);
        List<Line> lines = new ArrayList<>();
        boolean frontMatter = false;
        boolean frontMatterDone = false;
        for (int i = 0; i < raw.length; i++) {
            String value = raw[i];
            String trimmed = value.strip();
            if (!frontMatterDone && i == firstNonBlank(raw)) {
                if ("---".equals(trimmed)) {
                    frontMatter = true;
                    continue;
                }
                frontMatterDone = true;
            }
            if (frontMatter) {
                if ("---".equals(trimmed)) {
                    frontMatter = false;
                    frontMatterDone = true;
                }
                continue;
            }
            lines.add(new Line(i + 1, value));
        }
        return lines;
    }

    private static int firstNonBlank(String[] raw) {
        for (int i = 0; i < raw.length; i++) {
            if (!raw[i].isBlank()) {
                return i;
            }
        }
        return -1;
    }

    private static int firstMeaningful(List<Line> lines) {
        for (int i = 0; i < lines.size(); i++) {
            String text = statement(lines.get(i).text());
            if (!text.isEmpty()) {
                return i;
            }
        }
        return -1;
    }

    private static String statement(String raw) {
        String text = raw.strip();
        int comment = text.indexOf("%%");
        if (comment >= 0 && !insideQuote(text, comment)) {
            text = text.substring(0, comment).strip();
        }
        return text;
    }

    private static boolean insideQuote(String text, int index) {
        boolean quote = false;
        for (int i = 0; i < index && i < text.length(); i++) {
            if (text.charAt(i) == '"') {
                quote = !quote;
            }
        }
        return quote;
    }

    private static String detectType(String header) {
        String lower = header.strip().toLowerCase(Locale.ROOT);
        if (lower.startsWith("flowchart")) {
            return "flowchart";
        }
        if (lower.equals("graph") || lower.startsWith("graph ") || lower.startsWith("graph\t")) {
            return "flowchart";
        }
        if (lower.startsWith("sequencediagram")) {
            return "sequence";
        }
        if (lower.startsWith("classdiagram")) {
            return "class";
        }
        if (lower.startsWith("statediagram")) {
            return "state";
        }
        if (lower.startsWith("erdiagram")) {
            return "er";
        }
        if (lower.startsWith("gantt")) {
            return "gantt";
        }
        if (lower.startsWith("pie")) {
            return "pie";
        }
        if (lower.startsWith("mindmap")) {
            return "mindmap";
        }
        for (String type : LOOSE_TYPES) {
            if (lower.startsWith(type)) {
                return type;
            }
        }
        return null;
    }

    private static boolean oddQuoteCount(String text) {
        int quotes = 0;
        for (int i = 0; i < text.length(); i++) {
            if (text.charAt(i) == '"') {
                quotes++;
            }
        }
        return quotes % 2 != 0;
    }

    private static boolean bracketsBalanced(String text) {
        int square = 0;
        int round = 0;
        int curly = 0;
        boolean quote = false;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == '"') {
                quote = !quote;
                continue;
            }
            if (quote) {
                continue;
            }
            switch (c) {
                case '[' -> square++;
                case ']' -> square--;
                case '(' -> round++;
                case ')' -> round--;
                case '{' -> curly++;
                case '}' -> curly--;
                default -> {
                }
            }
            if (square < 0 || round < 0 || curly < 0) {
                return false;
            }
        }
        return square == 0 && round == 0 && curly == 0;
    }

    private static void collectNodeIds(String text, Set<String> nodes) {
        Matcher matcher = FLOW_EDGE.matcher(text);
        int last = 0;
        while (matcher.find()) {
            String segment = text.substring(last, matcher.start()).strip();
            String id = nodeId(segment);
            if (id != null) {
                nodes.add(id);
            }
            last = matcher.end();
        }
        String tail = text.substring(last).strip();
        String id = nodeId(tail);
        if (id != null) {
            // Edge labels such as 'A -- yes --> B' leave 'yes' in the first segment; labels are
            // harmless here because only the leading token is recorded.
            nodes.add(id);
        }
    }

    private static String nodeId(String segment) {
        String text = segment.strip();
        if (text.isEmpty()) {
            return null;
        }
        int end = 0;
        while (end < text.length()) {
            char c = text.charAt(end);
            if (Character.isWhitespace(c) || c == '[' || c == '(' || c == '{' || c == '>'
                    || c == '-' || c == '=' || c == '.' || c == '<' || c == '|') {
                break;
            }
            end++;
        }
        return end == 0 ? null : text.substring(0, end);
    }

    private static String firstToken(String text) {
        String value = text.strip();
        int end = 0;
        while (end < value.length() && !Character.isWhitespace(value.charAt(end))) {
            end++;
        }
        return end == 0 ? value : value.substring(0, end);
    }

    private static String abbreviate(String text) {
        String value = text.strip().replaceAll("\\s+", " ");
        return value.length() <= 60 ? value : value.substring(0, 57) + "...";
    }

    private static Issue issue(Line line, String code, String message, String hint) {
        return new Issue(line.number(), code, message, hint);
    }

    private static Result invalid(String type, List<Issue> issues, Map<String, Object> metrics) {
        return new Result(false, type, issues, metrics);
    }
}
