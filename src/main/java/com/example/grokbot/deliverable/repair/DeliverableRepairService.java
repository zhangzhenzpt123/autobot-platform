package com.example.grokbot.deliverable.repair;

import com.example.grokbot.agent.runtime.LlmGateway;
import com.example.grokbot.common.util.Texts;
import com.example.grokbot.deliverable.DeliverableFormat;
import com.example.grokbot.infrastructure.config.AutoBotProperties;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Mono;

/**
 * Repairs a deliverable that failed validation or quality checks.
 *
 * <p>The validation gate returns concrete, line-level problems (unclosed Mermaid subgraphs, a
 * dangling draw.io edge, a two-node mind map). This service turns those problems into a focused
 * repair prompt, asks the model to return the complete corrected document, and normalises the
 * answer (strips code fences and surrounding prose) so the renderer receives clean markup.
 *
 * <p>Repair is best effort by design: when no real model is configured, when the model times out
 * or when it returns nothing usable, the caller keeps the original failure/persist behaviour
 * instead of blocking the pipeline.
 */
@Component
public class DeliverableRepairService {

    private static final Logger log = LoggerFactory.getLogger(DeliverableRepairService.class);

    private static final String SYSTEM_PROMPT = """
            You are the REPAIR engine of an automated deliverable platform.
            You receive ONE deliverable document plus a list of concrete validation problems.
            Fix only the reported problems. Preserve the author's content, language, structure and
            intent; never invent new topics, numbers or sources.
            Return the COMPLETE corrected document in the requested format.
            Output the document only: no explanations before or after, no markdown fences unless
            the format itself is markdown.
            """;

    private static final Map<String, String> FORMAT_RULES = Map.of(
            "mermaid", """
                    - Keep the same diagram type on the first line.
                    - Close every subgraph/loop/alt/opt/par/rect/box with 'end'.
                    - Quote labels that contain ( ) [ ] { } or punctuation: A["text (detail)"].
                    - Sequence messages use 'A->>B: text' (the colon is required).
                    - Do not invent a new diagram; fix the reported lines.""",
            "mindmap", """
                    - Keep the JSON schema {"type":"mindmap","version":"1.0","title":...,
                      "root":{"id":...,"title":...,"children":[...]}}.
                    - Every topic needs a stable id and a short title; ids must stay unique.
                    - Keep at least 8 topics, 3 levels and 3 top-level branches.
                    - Output one JSON object only.""",
            "architecture", """
                    - Keep the JSON schema {"type":"architecture","title":...,"groups":[...],
                      "nodes":[...],"edges":[...]}.
                    - Every edge from/to must reference a declared node id.
                    - Every node.group must reference a declared group id (or be empty).
                    - Output one JSON object only.""",
            "drawio", """
                    - Output exactly one <mxfile>...</mxfile> document.
                    - Every edge source/target must reference an existing vertex id.
                    - Every shape needs a short value label.
                    - Do not add HTML or text outside the XML.""",
            "excalidraw", """
                    - Keep the JSON schema {"type":"excalidraw","elements":[...]}.
                    - Every element needs id, type, x, y, width, height and strokeColor.
                    - Text elements need "text"; keep shapes labelled.
                    - Output one JSON object only.""",
            "open-design", """
                    - Keep the JSON schema {"type":"open-design","version":"1.0","canvas":...,
                      "theme":...,"elements":[...]}.
                    - Elements must include type, x, y, width, height and visible content.
                    - Output one JSON object only.""",
            "svg", """
                    - Output exactly one <svg xmlns="http://www.w3.org/2000/svg" viewBox="...">
                      document.
                    - Escape &, < and > inside text content.
                    - No <script> and no <foreignObject>.
                    - Keep labels under 80 characters; split long text into several <text> lines.""",
            "html", """
                    - Output one complete HTML document starting with <!DOCTYPE html>.
                    - Inline <style> only; no external resources and no <script>.
                    - Exactly one <h1>; use <h2> for sections.
                    - Every <img> needs a descriptive alt attribute.""",
            "markdown", """
                    - Output Markdown only (no HTML).
                    - Exactly one '# Title', then '##' sections and '- ' bullets.
                    - Consecutive heading levels only; keep paragraphs short.""",
            "pptx", """
                    - Output the deck outline only: '# deck title', '## slide title',
                      '- bullet', '> speaker note', '---' between slides.
                    - 3-7 bullets per slide; every content slide needs a speaker note.
                    - Do not output XML, JSON or code fences.""");

    private final ObjectProvider<LlmGateway> llmGateway;
    private final AutoBotProperties properties;

    public DeliverableRepairService(ObjectProvider<LlmGateway> llmGateway,
            AutoBotProperties properties) {
        this.llmGateway = llmGateway;
        this.properties = properties;
    }

    /** Request for one repair attempt. */
    public record RepairRequest(DeliverableFormat format, String title, String goal, String source,
            List<String> issues, String userId, String botId, String taskId) {

        public RepairRequest {
            issues = issues == null ? List.of() : List.copyOf(issues);
        }

        public RepairRequest(DeliverableFormat format, String title, String goal, String source,
                List<String> issues) {
            this(format, title, goal, source, issues, null, null, null);
        }
    }

    /** Corrected source returned by the model. */
    public record RepairResult(String source, int chars) {
    }

    /** True when a real model is configured and reachable (deterministic mode cannot repair). */
    public boolean available() {
        LlmGateway gateway = llmGateway.getIfAvailable();
        return gateway != null && gateway.available()
                && !"deterministic".equalsIgnoreCase(gateway.provider());
    }

    /** Ask the model for a corrected document; {@code Mono.empty()} when repair is not possible. */
    public Mono<RepairResult> repair(RepairRequest request) {
        if (request == null || request.format() == null || Texts.isBlank(request.source())) {
            return Mono.empty();
        }
        LlmGateway gateway = llmGateway.getIfAvailable();
        if (gateway == null || !gateway.available()
                || "deterministic".equalsIgnoreCase(gateway.provider())) {
            return Mono.empty();
        }
        AutoBotProperties.Repair repair = properties.getDeliverable().getRepair();
        String userPrompt = buildUserPrompt(request, repair.getMaxSourceChars());
        java.util.Map<String, Object> options = new java.util.LinkedHashMap<>();
        options.put("purpose", "deliverable-repair");
        options.put("format", request.format().id());
        putIfPresent(options, "userId", request.userId());
        putIfPresent(options, "botId", request.botId());
        putIfPresent(options, "taskId", request.taskId());
        LlmGateway.LlmRequest llmRequest = new LlmGateway.LlmRequest(SYSTEM_PROMPT, userPrompt,
                List.of(), 0.1, maxTokens(request.format()), options);
        return gateway.stream(llmRequest)
                .timeout(repair.getTimeout())
                .collectList()
                .map(chunks -> sanitize(request.format(), String.join("", chunks)))
                .filter(text -> !text.isBlank())
                .filter(text -> !text.equals(request.source().strip()))
                .map(text -> new RepairResult(text, text.length()))
                .doOnNext(result -> log.info("Repaired {} deliverable ({} chars, {} issue(s))",
                        request.format().id(), result.chars(), request.issues().size()))
                .onErrorResume(error -> {
                    log.warn("Deliverable repair failed for {}: {}", request.format().id(),
                            error.toString());
                    return Mono.empty();
                });
    }

    String buildUserPrompt(RepairRequest request, int maxSourceChars) {
        StringBuilder prompt = new StringBuilder();
        prompt.append("Deliverable format: ").append(request.format().id()).append('\n');
        if (!Texts.isBlank(request.title())) {
            prompt.append("Title: ").append(request.title().strip()).append('\n');
        }
        if (!Texts.isBlank(request.goal())) {
            prompt.append("Original user request: ").append(abbreviate(request.goal().strip(), 600))
                    .append('\n');
        }
        prompt.append("\nProblems to fix:\n");
        if (request.issues().isEmpty()) {
            prompt.append("1. The document is too thin; add substance without changing the topic.\n");
        } else {
            int index = 1;
            for (String issue : request.issues()) {
                prompt.append(index++).append(". ").append(issue).append('\n');
            }
        }
        prompt.append("\nRules for this format:\n")
                .append(FORMAT_RULES.getOrDefault(request.format().id(),
                        "- Keep the existing structure and fix only the reported problems."))
                .append('\n');
        prompt.append("\nCurrent document:\n---BEGIN---\n")
                .append(truncate(request.source().strip(), maxSourceChars))
                .append("\n---END---\n");
        return prompt.toString();
    }

    /**
     * Removes markdown fences and surrounding prose, keeping only the document the renderer can
     * parse. Models frequently wrap XML/JSON in explanations even when told not to.
     */
    public static String sanitize(DeliverableFormat format, String raw) {
        if (raw == null) {
            return "";
        }
        String text = raw.strip();
        int fenceStart = text.indexOf("```");
        if (fenceStart >= 0) {
            int headerEnd = text.indexOf('\n', fenceStart);
            if (headerEnd > 0) {
                int fenceEnd = text.indexOf("```", headerEnd);
                text = fenceEnd > headerEnd
                        ? text.substring(headerEnd + 1, fenceEnd).strip()
                        : text.substring(headerEnd + 1).strip();
            }
        }
        if (format == null) {
            return text;
        }
        return switch (format) {
            case MERMAID -> fromMermaidHeader(text);
            case DRAWIO -> fromMarker(text, "<mxfile", "</mxfile>");
            case SVG -> fromMarker(text, "<svg", "</svg>");
            case HTML -> fromHtml(text);
            case MINDMAP, ARCHITECTURE, EXCALIDRAW, OPEN_DESIGN -> fromJson(text);
            case MARKDOWN, PPTX -> text;
        };
    }

    private static String fromMermaidHeader(String text) {
        String[] lines = text.split("\n", -1);
        String[] headers = {"flowchart", "graph ", "sequencediagram", "classdiagram",
                "statediagram", "erdiagram", "gantt", "pie", "journey", "mindmap", "timeline",
                "gitgraph", "quadrantchart", "xychart", "requirementdiagram", "c4"};
        for (int i = 0; i < lines.length; i++) {
            String lower = lines[i].strip().toLowerCase(Locale.ROOT);
            for (String header : headers) {
                if (lower.startsWith(header)) {
                    StringBuilder result = new StringBuilder();
                    for (int j = i; j < lines.length; j++) {
                        result.append(lines[j]).append('\n');
                    }
                    return result.toString().strip();
                }
            }
        }
        return text;
    }

    private static String fromHtml(String text) {
        int doctype = text.toLowerCase(Locale.ROOT).indexOf("<!doctype");
        int html = text.toLowerCase(Locale.ROOT).indexOf("<html");
        int start = doctype >= 0 ? doctype : html;
        if (start < 0) {
            return text;
        }
        String result = text.substring(start);
        int end = result.toLowerCase(Locale.ROOT).lastIndexOf("</html>");
        if (end >= 0) {
            result = result.substring(0, end + "</html>".length());
        }
        return result.strip();
    }

    private static String fromMarker(String text, String open, String close) {
        String lower = text.toLowerCase(Locale.ROOT);
        int start = lower.indexOf(open.toLowerCase(Locale.ROOT));
        if (start < 0) {
            return text;
        }
        String result = text.substring(start);
        if (close != null) {
            int end = result.toLowerCase(Locale.ROOT).lastIndexOf(close.toLowerCase(Locale.ROOT));
            if (end >= 0) {
                result = result.substring(0, end + close.length());
            }
        }
        return result.strip();
    }

    private static String fromJson(String text) {
        int start = text.indexOf('{');
        int end = text.lastIndexOf('}');
        if (start < 0 || end <= start) {
            return text;
        }
        return text.substring(start, end + 1).strip();
    }

    private static void putIfPresent(java.util.Map<String, Object> options, String key,
            String value) {
        if (value != null && !value.isBlank()) {
            options.put(key, value);
        }
    }

    private static int maxTokens(DeliverableFormat format) {
        return switch (format) {
            case MERMAID, MARKDOWN, PPTX -> 4000;
            default -> 6000;
        };
    }

    private static String truncate(String text, int maxChars) {
        int limit = Math.max(2000, maxChars);
        if (text.length() <= limit) {
            return text;
        }
        int head = (int) (limit * 0.6);
        int tail = limit - head;
        return text.substring(0, head) + "\n... (truncated) ...\n"
                + text.substring(text.length() - tail);
    }

    private static String abbreviate(String text, int limit) {
        return text.length() <= limit ? text : text.substring(0, limit - 3) + "...";
    }
}
