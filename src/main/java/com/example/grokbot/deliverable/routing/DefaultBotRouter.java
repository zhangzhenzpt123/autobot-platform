package com.example.grokbot.deliverable.routing;

import com.example.grokbot.agent.runtime.LlmGateway;
import com.example.grokbot.bot.domain.BotProfile;
import com.example.grokbot.common.error.InvalidRequestException;
import com.example.grokbot.common.util.Texts;
import com.example.grokbot.deliverable.BuiltinBotService;
import com.example.grokbot.deliverable.DeliverableFormat;
import java.time.Duration;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Mono;

/**
 * Default router: explicit selections first, then weighted keyword analysis of the request, then an
 * optional LLM classification for ambiguous inputs, and finally a safe Markdown default.
 *
 * <p>The keyword stage is deterministic and offline, so automatic routing keeps working without an
 * LLM key and never becomes the bottleneck for clear requests (for example “生成 HTML 页面” or
 * “画架构图”). Only genuinely ambiguous requests invoke the model, bounded by a timeout.
 */
@Service
public class DefaultBotRouter implements BotRouter {

    private static final Logger log = LoggerFactory.getLogger(DefaultBotRouter.class);

    private static final Map<DeliverableFormat, List<Keyword>> KEYWORDS = buildKeywords();

    private static final String ROUTER_SYSTEM_PROMPT = """
            You are BOT_ROUTER for a deliverable platform.
            Choose the best deliverable format for the user request.
            Allowed formats: html, markdown, drawio, excalidraw, mermaid, open-design, svg, pptx.
            Rules:
            - pptx: PowerPoint / slides / presentation deck / pitch deck / 幻灯片 / 演示文稿 / 路演
            - html: standalone web page / landing page / dashboard / HTML deliverable
            - markdown: document, report, notes, summary, release notes, README
            - drawio: ANY diagram supported by draw.io: architecture, flowchart, BPMN, swimlane,
              UML class/component/deployment/sequence/use-case/state, ER, network topology,
              rack, org chart, mind map, wireframe, floor plan, Gantt/timeline
            
            - excalidraw: whiteboard, hand-drawn sketch, mind map, brainstorming board
            Reply with ONLY a JSON object:
            {"format":"html|markdown|drawio|excalidraw|mermaid|open-design|svg|pptx","confidence":0.0,"reason":"short reason"}
            """;

    private final BuiltinBotService builtinBotService;
    private final ObjectProvider<LlmGateway> llmGateway;

    public DefaultBotRouter(BuiltinBotService builtinBotService,
            ObjectProvider<LlmGateway> llmGateway) {
        this.builtinBotService = builtinBotService;
        this.llmGateway = llmGateway;
    }

    @Override
    public Mono<BotRouteResult> route(String userId, String prompt, String explicitFormat,
            String explicitBotId) {
        return Mono.defer(() -> {
            if (Texts.isBlank(userId)) {
                return Mono.error(new InvalidRequestException("userId is required for bot routing"));
            }
            String text = prompt == null ? "" : prompt.strip();
            if (!Texts.isBlank(explicitBotId)) {
                return builtinBotService.formatForBot(userId, explicitBotId)
                        .flatMap(format -> format
                                .map(value -> withBot(userId, value, "用户指定 Bot", 1.0,
                                        List.of("botId=" + explicitBotId), false))
                                .orElseGet(() -> routeByContent(userId, text, explicitFormat)));
            }
            return routeByContent(userId, text, explicitFormat);
        });
    }

    private Mono<BotRouteResult> routeByContent(String userId, String text, String explicitFormat) {
        if (!Texts.isBlank(explicitFormat)) {
            DeliverableFormat format;
            try {
                format = DeliverableFormat.from(explicitFormat);
            } catch (InvalidRequestException error) {
                return Mono.error(error);
            }
            return withBot(userId, format, "用户指定格式", 1.0,
                    List.of("format=" + format.id()), false);
        }
        Match match = analyse(text);
        if (match.confidence() >= 0.8) {
            return withBot(userId, match.format(), match.reason(), match.confidence(),
                    match.signals(), false);
        }
        return classifyWithModel(text)
                .flatMap(classified -> {
                    if (classified.isPresent()) {
                        ModelChoice choice = classified.get();
                        return withBot(userId, choice.format(), "模型分析：" + choice.reason(),
                                choice.confidence(), match.signals(), true);
                    }
                    return withBot(userId, match.format(), match.reason(), match.confidence(),
                            match.signals(), false);
                });
    }

    /** Deterministic keyword scoring over the user's request. */
    Match analyse(String text) {
        String lower = text == null ? "" : text.toLowerCase(Locale.ROOT);
        Map<DeliverableFormat, Integer> scores = new EnumMap<>(DeliverableFormat.class);
        Map<DeliverableFormat, LinkedHashSet<String>> signals = new EnumMap<>(DeliverableFormat.class);
        for (DeliverableFormat format : DeliverableFormat.values()) {
            scores.put(format, 0);
            signals.put(format, new LinkedHashSet<>());
        }
        for (Map.Entry<DeliverableFormat, List<Keyword>> entry : KEYWORDS.entrySet()) {
            for (Keyword keyword : entry.getValue()) {
                if (lower.contains(keyword.text())) {
                    scores.merge(entry.getKey(), keyword.weight(), Integer::sum);
                    signals.get(entry.getKey()).add(keyword.text());
                }
            }
        }
        DeliverableFormat best = DeliverableFormat.MARKDOWN;
        int bestScore = Integer.MIN_VALUE;
        int secondScore = 0;
        for (DeliverableFormat format : DeliverableFormat.values()) {
            int score = scores.get(format);
            if (score > bestScore) {
                secondScore = Math.max(secondScore, bestScore);
                bestScore = score;
                best = format;
            } else if (score > secondScore) {
                secondScore = score;
            }
        }
        List<String> matched = new ArrayList<>(signals.get(best));
        if (bestScore >= 6) {
            double confidence = Math.min(0.95, 0.78 + bestScore * 0.01);
            return new Match(best, confidence, "输入包含明确的 " + best.label() + " 信号",
                    matched);
        }
        if (bestScore >= 3 && bestScore - secondScore >= 1) {
            return new Match(best, 0.62, "输入倾向 " + best.label() + "，命中关键词",
                    matched);
        }
        if (bestScore > 0) {
            return new Match(best, 0.45, "仅检测到弱信号，选择最接近的 " + best.label(),
                    matched);
        }
        return new Match(DeliverableFormat.MARKDOWN, 0.35,
                "未检测到明确格式信号，默认 Markdown 文档", List.of());
    }

    private Mono<Optional<ModelChoice>> classifyWithModel(String text) {
        LlmGateway gateway = llmGateway.getIfAvailable();
        if (gateway == null || "deterministic".equalsIgnoreCase(gateway.provider())
                || Texts.isBlank(text)) {
            return Mono.just(Optional.empty());
        }
        LlmGateway.LlmRequest request = new LlmGateway.LlmRequest(ROUTER_SYSTEM_PROMPT, text,
                List.of(), 0.0, 120, Map.of("purpose", "bot-routing"));
        return gateway.json(request)
                .timeout(Duration.ofSeconds(8))
                .map(this::parseModelChoice)
                .onErrorResume(error -> {
                    log.debug("Bot routing model classification failed: {}", error.toString());
                    return Mono.just(Optional.empty());
                });
    }

    private Optional<ModelChoice> parseModelChoice(String raw) {
        if (Texts.isBlank(raw)) {
            return Optional.empty();
        }
        String cleaned = raw.strip();
        if (cleaned.startsWith("```")) {
            int newline = cleaned.indexOf('\n');
            if (newline > 0) {
                cleaned = cleaned.substring(newline + 1).strip();
            }
        }
        if (cleaned.endsWith("```")) {
            cleaned = cleaned.substring(0, cleaned.length() - 3).strip();
        }
        try {
            var json = com.example.grokbot.common.util.JsonUtils.read(cleaned);
            String formatId = json.path("format").asText("");
            if (formatId.isBlank()) {
                return Optional.empty();
            }
            DeliverableFormat format = DeliverableFormat.from(formatId);
            double confidence = json.path("confidence").asDouble(0.6);
            confidence = Math.max(0.3, Math.min(0.95, confidence));
            String reason = json.path("reason").asText("模型选择该格式");
            return Optional.of(new ModelChoice(format, confidence, reason));
        } catch (RuntimeException error) {
            return Optional.empty();
        }
    }

    private Mono<BotRouteResult> withBot(String userId, DeliverableFormat format, String reason,
            double confidence, List<String> signals, boolean usedModel) {
        return builtinBotService.ensureBuiltins(userId)
                .filter(bot -> format.id().equals(String.valueOf(
                        bot.config().get("builtinFormat"))))
                .next()
                .map(bot -> new BotRouteResult(bot.botId(), bot.name(), format.id(),
                        format.label(), confidence, reason, signals, usedModel))
                .switchIfEmpty(Mono.error(new InvalidRequestException(
                        "No built-in bot is available for format " + format.id())));
    }

    private static Map<DeliverableFormat, List<Keyword>> buildKeywords() {
        Map<DeliverableFormat, List<Keyword>> map = new EnumMap<>(DeliverableFormat.class);
        map.put(DeliverableFormat.HTML, List.of(
                new Keyword("html", 3), new Keyword("网页", 3), new Keyword("页面", 3),
                new Keyword("官网", 3), new Keyword("落地页", 3), new Keyword("单页", 2),
                new Keyword("前端", 2), new Keyword("dashboard", 2),
                new Keyword("landing page", 3), new Keyword("web page", 2), new Keyword("h5", 2)));
        map.put(DeliverableFormat.MARKDOWN, List.of(
                new Keyword("markdown", 3), new Keyword(".md", 3), new Keyword("文档", 3),
                new Keyword("报告", 3), new Keyword("说明", 2), new Keyword("纪要", 3),
                new Keyword("总结", 3), new Keyword("方案", 2), new Keyword("手册", 3),
                new Keyword("readme", 3), new Keyword("发布说明", 4), new Keyword("白皮书", 3),
                new Keyword("规范", 3), new Keyword("简报", 2), new Keyword("复盘", 2)));
        map.put(DeliverableFormat.MINDMAP, List.of(
                new Keyword("思维导图", 8), new Keyword("脑图", 8), new Keyword("mindmap", 8),
                new Keyword("mind map", 8), new Keyword("mind-map", 8), new Keyword("xmind", 8),
                new Keyword("心智图", 8), new Keyword("概念图", 6), new Keyword("知识树", 5)));
        map.put(DeliverableFormat.ARCHITECTURE, List.of(
                new Keyword("系统架构图", 10), new Keyword("系统架构", 8),
                new Keyword("微服务架构", 8), new Keyword("云原生架构", 8),
                new Keyword("技术架构", 7), new Keyword("部署架构", 7),
                new Keyword("平台架构", 7), new Keyword("架构蓝图", 8),
                new Keyword("架构设计", 6), new Keyword("c4 模型", 8), new Keyword("c4 model", 8),
                new Keyword("architecture diagram", 8), new Keyword("系统蓝图", 6)));
        map.put(DeliverableFormat.DRAWIO, List.of(
                new Keyword("drawio", 6), new Keyword("draw.io", 6), new Keyword("架构图", 4),
                new Keyword("流程图", 4), new Keyword("拓扑图", 4), new Keyword("部署图", 4),
                new Keyword("组件图", 4), new Keyword("系统图", 3), new Keyword("时序图", 3),
                new Keyword("架构", 2), new Keyword("流程", 1), new Keyword("bpmn", 5),
                new Keyword("uml", 5), new Keyword("类图", 4), new Keyword("用例图", 4),
                new Keyword("状态图", 3), new Keyword("状态机", 3), new Keyword("er 图", 4),
                new Keyword("er图", 4), new Keyword("er diagram", 4), new Keyword("数据库设计图", 4),
                new Keyword("网络拓扑", 4), new Keyword("机架图", 4), new Keyword("组织架构", 4),
                new Keyword("组织架构图", 5), new Keyword("泳道图", 4), new Keyword("swimlane", 4),
                new Keyword("线框图", 4), new Keyword("wireframe", 4), new Keyword("平面图", 4),
                new Keyword("甘特图", 4), new Keyword("gantt", 3), new Keyword("mind map", 3),
                new Keyword("思维导图", 3)));
        map.put(DeliverableFormat.EXCALIDRAW, List.of(
                new Keyword("excalidraw", 4), new Keyword("白板", 4), new Keyword("手绘", 3),
                new Keyword("草图", 3), new Keyword("脑图", 3), new Keyword("思维导图", 4),
                new Keyword("涂鸦", 3), new Keyword("流程白板", 5), new Keyword("示意图", 2)));
        map.put(DeliverableFormat.MERMAID, List.of(
                new Keyword("mermaid", 5), new Keyword("mmd", 4), new Keyword("甘特图", 4),
                new Keyword("类图", 4), new Keyword("状态图", 4), new Keyword("er 图", 4),
                new Keyword("er图", 4), new Keyword("饼图", 4), new Keyword("时间线", 3),
                new Keyword("journey", 3), new Keyword("flowchart", 4), new Keyword("graph td", 3),
                new Keyword("graph lr", 3)));
        map.put(DeliverableFormat.SVG, List.of(
                new Keyword("svg", 5), new Keyword("矢量图", 4), new Keyword("矢量", 3),
                new Keyword("矢量插画", 4), new Keyword("图标", 3), new Keyword("icon", 3),
                new Keyword("插画", 3), new Keyword("信息图", 3), new Keyword("vector", 3),
                new Keyword("可缩放", 2)));
        map.put(DeliverableFormat.OPEN_DESIGN, List.of(
                new Keyword("open design", 5), new Keyword("opendesign", 5),
                new Keyword("open-design", 5), new Keyword("设计稿", 4), new Keyword("ui 设计", 4),
                new Keyword("ui设计", 4), new Keyword("界面设计", 4), new Keyword("原型图", 4),
                new Keyword("原型", 3), new Keyword("mockup", 3), new Keyword("wireframe", 3),
                new Keyword("设计系统", 4), new Keyword("组件库", 3), new Keyword("高保真", 3)));
        map.put(DeliverableFormat.PPTX, List.of(
                new Keyword("pptx", 6), new Keyword("ppt", 5), new Keyword("powerpoint", 6),
                new Keyword("幻灯片", 5), new Keyword("演示文稿", 5), new Keyword("演示文档", 5),
                new Keyword("路演", 5), new Keyword("pitch deck", 6), new Keyword("slide deck", 6),
                new Keyword("slides", 4), new Keyword("keynote", 4), new Keyword("汇报材料", 4),
                new Keyword("演示", 3), new Keyword("deck", 3)));
        return Map.copyOf(map);
    }

    private record Keyword(String text, int weight) {
    }

    record Match(DeliverableFormat format, double confidence, String reason,
            List<String> signals) {
    }

    private record ModelChoice(DeliverableFormat format, double confidence, String reason) {
    }
}