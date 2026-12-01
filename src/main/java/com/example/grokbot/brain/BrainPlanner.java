package com.example.grokbot.brain;

import com.example.grokbot.agent.runtime.LlmGateway;
import com.example.grokbot.common.error.InvalidRequestException;
import com.example.grokbot.common.util.Texts;
import com.example.grokbot.deliverable.DeliverableFormat;
import com.example.grokbot.deliverable.routing.BotRouteResult;
import com.example.grokbot.deliverable.routing.BotRouter;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Mono;

/**
 * Brain Bot planner: decomposes the user request and decides which deliverable bots to dispatch.
 *
 * <p>A real LLM produces a structured plan when available; otherwise (or on failure) a
 * deterministic plan is derived from the single-bot router plus a Markdown/HTML companion. Explicit
 * requested formats always win.
 */
@Component
public class BrainPlanner {

    private static final Logger log = LoggerFactory.getLogger(BrainPlanner.class);

    private static final String SYSTEM_PROMPT = """
            You are the BRAIN PLANNER of a persistent multi-agent platform.
            Decompose the user request and choose which specialized deliverable bots should execute it.
            Available bot formats:
            - html: standalone web page / landing page
            - markdown: documents, reports, release notes
            - drawio: any draw.io diagram type (architecture, flowchart, BPMN, UML, ER, network, org chart, swimlane, wireframe, floor plan)
            - excalidraw: whiteboard / hand-drawn brainstorm boards
            - mermaid: Mermaid diagram source (flowchart, sequence, class, state, ER, gantt)
            - open-design: UI mockup / design system / Open Design JSON design
            - svg: SVG vector illustration / icon / editable vector graphic
            Choose 1-4 formats that best cover the request. Prefer parallel execution for independent
            deliverables, serial only when one clearly depends on another.
            Reply with ONLY a JSON object:
            {"summary":"one line coordination summary",
             "mode":"parallel|serial",
             "formats":["html","markdown"],
             "aggregationFormat":"html|markdown|drawio|excalidraw|mermaid|open-design|svg",
             "steps":[{"title":"...","botFormat":"html","goal":"..."}]}
            """;

    private final BotRouter botRouter;
    private final ObjectProvider<LlmGateway> llmGateway;

    public BrainPlanner(BotRouter botRouter, ObjectProvider<LlmGateway> llmGateway) {
        this.botRouter = botRouter;
        this.llmGateway = llmGateway;
    }

    public Mono<BrainPlan> plan(String userId, String prompt, String requestedMode,
            String requestedFormat, List<String> requestedFormats) {
        String mode = normalizeMode(requestedMode);
        String aggregation = normalizeFormat(requestedFormat, "html");
        List<String> explicitFormats = normalizeFormats(requestedFormats);
        Mono<BrainPlan> fallback = deterministicPlan(userId, prompt, mode, aggregation,
                explicitFormats);
        LlmGateway gateway = llmGateway.getIfAvailable();
        if (gateway == null || "deterministic".equalsIgnoreCase(gateway.provider())) {
            return fallback;
        }
        LlmGateway.LlmRequest request = new LlmGateway.LlmRequest(SYSTEM_PROMPT,
                "User request:\n" + prompt + "\n\nRequested mode: " + mode
                        + "\nRequested aggregation format: " + aggregation
                        + (explicitFormats.isEmpty() ? ""
                                : "\nRequired formats: " + explicitFormats),
                List.of(), 0.1, 700, java.util.Map.of("purpose", "brain-plan"));
        return gateway.complete(request)
                .timeout(Duration.ofSeconds(60))
                .map(response -> parsePlan(response.content(), mode, aggregation, explicitFormats))
                .filter(plan -> plan != null)
                .switchIfEmpty(Mono.defer(() -> {
                    log.info("Brain planner model returned no usable plan; using deterministic plan");
                    return fallback;
                }))
                .onErrorResume(error -> {
                    log.warn("Brain planner model call failed, using deterministic plan: {}",
                            error.toString());
                    return fallback;
                });
    }

    private Mono<BrainPlan> deterministicPlan(String userId, String prompt, String mode,
            String aggregation, List<String> explicitFormats) {
        if (!explicitFormats.isEmpty()) {
            return Mono.just(buildPlan(prompt, mode, aggregation, explicitFormats, false,
                    "使用用户指定的 Bot 格式进行协调"));
        }
        return botRouter.route(userId, prompt, null, null)
                .map(route -> {
                    List<String> formats = new ArrayList<>();
                    formats.add(route.format());
                    String companion = "markdown".equals(route.format()) ? "html" : "markdown";
                    formats.add(companion);
                    return buildPlan(prompt, mode, aggregation, formats, false,
                            "大脑根据输入选择 " + route.format() + " 主产物 + " + companion + " 汇总");
                });
    }

    private BrainPlan buildPlan(String prompt, String mode, String aggregation,
            List<String> formats, boolean usedModel, String summary) {
        List<BrainStep> steps = new ArrayList<>();
        for (String format : formats) {
            String label = DeliverableFormat.from(format).label();
            steps.add(new BrainStep("生成 " + label + " 交付物", format, prompt));
        }
        return new BrainPlan(summary, mode, formats, aggregation, steps, usedModel);
    }

    private BrainPlan parsePlan(String raw, String requestedMode, String requestedFormat,
            List<String> explicitFormats) {
        if (Texts.isBlank(raw)) {
            return null;
        }
        String cleaned = raw.strip();
        if (cleaned.startsWith("\u0060\u0060\u0060")) {
            int newline = cleaned.indexOf('\n');
            if (newline > 0) {
                cleaned = cleaned.substring(newline + 1).strip();
            }
        }
        if (cleaned.endsWith("\u0060\u0060\u0060")) {
            cleaned = cleaned.substring(0, cleaned.length() - 3).strip();
        }
        try {
            var json = com.example.grokbot.common.util.JsonUtils.read(cleaned);
            String summary = json.path("summary").asText("大脑协调多个 Bot 完成交付");
            String mode = normalizeMode(json.path("mode").asText(requestedMode));
            String aggregation = normalizeFormat(json.path("aggregationFormat").asText(""),
                    requestedFormat);
            List<String> formats = new ArrayList<>();
            for (var node : json.path("formats")) {
                String value = normalizeFormat(node.asText(""), null);
                if (value != null && !formats.contains(value)) {
                    formats.add(value);
                }
            }
            if (!explicitFormats.isEmpty()) {
                formats = new ArrayList<>(explicitFormats);
            }
            if (formats.isEmpty()) {
                return null;
            }
            List<BrainStep> steps = new ArrayList<>();
            for (var node : json.path("steps")) {
                String format = normalizeFormat(node.path("botFormat").asText(""), null);
                String title = node.path("title").asText("生成 " + format + " 交付物");
                String goal = node.path("goal").asText("");
                if (format != null) {
                    steps.add(new BrainStep(title, format, Texts.isBlank(goal) ? "" : goal));
                }
            }
            if (steps.isEmpty()) {
                for (String format : formats) {
                    steps.add(new BrainStep("生成 " + DeliverableFormat.from(format).label()
                            + " 交付物", format, ""));
                }
            }
            return new BrainPlan(summary, mode, formats, aggregation, steps, true);
        } catch (RuntimeException error) {
            log.debug("Unable to parse brain plan JSON: {}", error.toString());
            return null;
        }
    }

    private List<String> normalizeFormats(List<String> raw) {
        if (raw == null || raw.isEmpty()) {
            return List.of();
        }
        Set<String> formats = new LinkedHashSet<>();
        for (String value : raw) {
            if (value == null || value.isBlank() || "auto".equalsIgnoreCase(value)) {
                continue;
            }
            formats.add(DeliverableFormat.from(value).id());
        }
        return List.copyOf(formats);
    }

    private String normalizeMode(String raw) {
        String mode = raw == null ? "parallel" : raw.trim().toLowerCase(Locale.ROOT);
        return switch (mode) {
            case "", "parallel", "并行", "concurrent" -> "parallel";
            case "serial", "sequential", "串行" -> "serial";
            default -> throw new InvalidRequestException(
                    "Unsupported brain mode: " + raw + " (parallel|serial)");
        };
    }

    private String normalizeFormat(String raw, String fallback) {
        if (Texts.isBlank(raw) || "auto".equalsIgnoreCase(raw.trim())) {
            return fallback;
        }
        return DeliverableFormat.from(raw).id();
    }
}