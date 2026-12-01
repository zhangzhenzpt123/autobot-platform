package com.example.grokbot.deliverable.ensemble;

import com.example.grokbot.agent.runtime.LlmGateway;
import com.example.grokbot.common.util.Texts;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Mono;

/**
 * Aggregates the outputs of several bots into one consolidated Markdown report.
 *
 * <p>Uses the configured LLM for a genuine synthesis when a real provider is available, and falls
 * back to a deterministic structured report otherwise (or when the model call fails). The final
 * report is later rendered into the requested deliverable format by the template generator.
 */
@Component
public class EnsembleSynthesizer {

    private static final Logger log = LoggerFactory.getLogger(EnsembleSynthesizer.class);
    private static final DateTimeFormatter TIMESTAMP =
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm 'UTC'").withZone(ZoneOffset.UTC);
    private static final int MAX_PARTICIPANT_CHARS = 1200;

    private static final String SYSTEM_PROMPT = """
            You are ENSEMBLE_SYNTHESIZER for a multi-bot deliverable platform.
            Several specialized bots worked on the same user request, in parallel or serially.
            Produce ONE consolidated Markdown deliverable that:
            1. starts with an executive summary of the combined result;
            2. includes a short overview table of contributors (bot, format, status);
            3. summarises the key findings/outputs of each contributor under its own heading;
            4. calls out conflicts, gaps and next actions;
            5. references contributor artifacts when provided.
            Preserve facts; do not invent details. Output Markdown only, no code fences.
            """;

    private final ObjectProvider<LlmGateway> llmGateway;

    public EnsembleSynthesizer(ObjectProvider<LlmGateway> llmGateway) {
        this.llmGateway = llmGateway;
    }

    public Mono<Synthesis> synthesize(EnsembleRun run) {
        String fallback = deterministic(run);
        LlmGateway gateway = llmGateway.getIfAvailable();
        if (gateway == null || "deterministic".equalsIgnoreCase(gateway.provider())) {
            return Mono.just(new Synthesis(fallback, false));
        }
        java.util.Map<String, Object> options = new java.util.LinkedHashMap<>();
        options.put("purpose", "ensemble-synthesis");
        if (run.userId() != null && !run.userId().isBlank()) {
            options.put("userId", run.userId());
        }
        LlmGateway.LlmRequest request = new LlmGateway.LlmRequest(SYSTEM_PROMPT,
                buildUserPrompt(run), List.of(), 0.2, 2400, options);
        // Streaming avoids the synchronous chat client's short read timeout for long reports:
        // chunks arrive continuously while the final consolidated report is generated.
        return gateway.stream(request)
                .timeout(Duration.ofSeconds(120))
                .collectList()
                .map(chunks -> {
                    String content = String.join("", chunks).strip();
                    if (content.length() < 40) {
                        return new Synthesis(fallback, false);
                    }
                    return new Synthesis(content, true);
                })
                .onErrorResume(error -> {
                    log.warn("Ensemble synthesis model call failed, using deterministic report: {}",
                            error.toString());
                    return Mono.just(new Synthesis(fallback, false));
                });
    }

    private String buildUserPrompt(EnsembleRun run) {
        StringBuilder prompt = new StringBuilder();
        prompt.append("User request:\n").append(run.prompt()).append("\n\n");
        prompt.append("Run mode: ").append(run.mode()).append("\n");
        prompt.append("Requested final format: ").append(run.aggregationFormat()).append("\n\n");
        int index = 1;
        for (EnsembleParticipant participant : run.participants()) {
            prompt.append("### Contributor ").append(index++).append(": ")
                    .append(participant.botName()).append(" (").append(participant.format())
                    .append(")\n");
            prompt.append("Status: ").append(participant.status()).append("\n");
            if (!Texts.isBlank(participant.artifactName())) {
                prompt.append("Artifact: ").append(participant.artifactName()).append("\n");
            }
            prompt.append("Output (condensed):\n")
                    .append(compact(participant))
                    .append("\n\n");
        }
        if (!Texts.isBlank(run.error())) {
            prompt.append("Run error: ").append(run.error()).append("\n");
        }
        return prompt.toString();
    }

    /**
     * Condenses a participant output for the synthesis prompt: strips markup (HTML/XML/JSON
     * noise) and keeps a compact excerpt so the aggregation request stays fast and reliable.
     */
    private String compact(EnsembleParticipant participant) {
        String summary = participant.summary();
        if (summary == null || summary.isBlank()) {
            return "（无输出）";
        }
        String format = participant.format() == null ? "" : participant.format();
        String text = summary;
        if ("html".equalsIgnoreCase(format)) {
            text = text.replaceAll("(?is)<style[^>]*>.*?</style>", " ")
                    .replaceAll("(?is)<script[^>]*>.*?</script>", " ")
                    .replaceAll("(?s)<[^>]+>", " ");
        } else if ("drawio".equalsIgnoreCase(format)) {
            text = text.replaceAll("(?s)<[^>]+>", " ");
        }
        text = text.replace("&nbsp;", " ").replace("&amp;", "&")
                .replace("&lt;", "<").replace("&gt;", ">")
                .replaceAll("\\s+", " ").strip();
        return Texts.truncate(text, MAX_PARTICIPANT_CHARS);
    }

    /** Deterministic structured report used offline and as a safe fallback. */
    public String deterministic(EnsembleRun run) {
        List<EnsembleParticipant> participants = run.participants();
        long succeeded = participants.stream().filter(EnsembleParticipant::succeeded).count();
        StringBuilder markdown = new StringBuilder();
        markdown.append("# ").append(run.title() == null ? "多 Bot 协作交付" : run.title()).append("\n\n");
        markdown.append("> 由 ").append(participants.size()).append(" 个交付物 Bot 以 ")
                .append("serial".equalsIgnoreCase(run.mode()) ? "串行" : "并行")
                .append(" 方式协作生成；成功 ").append(succeeded).append("/")
                .append(participants.size()).append("。\n\n");
        markdown.append("**用户目标**：").append(run.prompt()).append("\n\n");
        markdown.append("## 执行概览\n\n");
        markdown.append("| # | Bot | 格式 | 状态 | 产物 |\n")
                .append("| --- | --- | --- | --- | --- |\n");
        int index = 1;
        for (EnsembleParticipant participant : participants) {
            markdown.append("| ").append(index++).append(" | ")
                    .append(participant.botName()).append(" | ")
                    .append(participant.format()).append(" | ")
                    .append(participant.status()).append(" | ")
                    .append(participant.artifactName() == null ? "—" : participant.artifactName())
                    .append(" |\n");
        }
        markdown.append("\n## 各 Bot 输出\n\n");
        index = 1;
        for (EnsembleParticipant participant : participants) {
            markdown.append("### ").append(index++).append(". ")
                    .append(participant.botName()).append("（").append(participant.format())
                    .append("）\n\n");
            if (participant.succeeded() && !Texts.isBlank(participant.summary())) {
                markdown.append(Texts.truncate(participant.summary(), MAX_PARTICIPANT_CHARS))
                        .append("\n\n");
            } else if (!Texts.isBlank(participant.error())) {
                markdown.append("执行失败：").append(participant.error()).append("\n\n");
            } else {
                markdown.append("（无输出）\n\n");
            }
            if (!Texts.isBlank(participant.artifactName())) {
                markdown.append("产物：「").append(participant.artifactName()).append("」")
                        .append(participant.artifactId() == null ? ""
                                : "（" + participant.artifactId() + "）")
                        .append("\n\n");
            }
        }
        markdown.append("## 汇总结论\n\n");
        markdown.append("- 参与者：").append(participants.size()).append(" 个 Bot；成功 ")
                .append(succeeded).append(" 个，失败 ")
                .append(participants.size() - succeeded).append(" 个。\n");
        markdown.append("- 本报告由平台汇总各 Bot 输出生成，最终交付格式：")
                .append(run.aggregationFormat()).append("。\n");
        markdown.append("- 建议人工复核失败/缺失部分后再对外发布。\n\n");
        markdown.append("*Generated by AutoBot Ensemble · ")
                .append(TIMESTAMP.format(Instant.now())).append("*\n");
        return markdown.toString();
    }

    public record Synthesis(String markdown, boolean usedModel) {
    }
}