package com.example.grokbot.infrastructure.model;

import com.example.grokbot.agent.runtime.LlmGateway;
import com.example.grokbot.usage.TokenUsage;
import com.example.grokbot.usage.TokenUsageRecorder;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

/**
 * Offline deterministic gateway. It produces stable, structured outputs for the platform's
 * internal prompts (planning, memory extraction, risk review) so the whole platform runs and is
 * testable without any API key or network access.
 */
public class DeterministicLlmGateway implements LlmGateway {

    private static final String PLANNER_MARKER = "ORCHESTRATION_PLANNER";
    private static final String MEMORY_MARKER = "MEMORY_EXTRACTOR";
    private static final String REVIEW_MARKER = "RISK_REVIEWER";
    private static final String SYNTHESIS_MARKER = "RESULT_SYNTHESIZER";
    private static final String ROUTER_MARKER = "BOT_ROUTER";

    private final String modelName;
    private TokenUsageRecorder usageRecorder;

    public DeterministicLlmGateway(String modelName) {
        this.modelName = modelName;
    }

    /** Set after construction because the recorder lives in a sibling module. */
    public void setUsageRecorder(TokenUsageRecorder usageRecorder) {
        this.usageRecorder = usageRecorder;
    }

    @Override
    public Mono<LlmResponse> complete(LlmRequest request) {
        return Mono.fromSupplier(() -> {
            Map<String, Object> usage = Map.of(
                    "promptTokens", promptTokens(request),
                    "completionTokens", 64,
                    "provider", provider());
            recordUsage(request, usage);
            return new LlmResponse(answer(request), modelName, usage);
        });
    }

    @Override
    public Flux<String> stream(LlmRequest request) {
        List<String> chunks = new ArrayList<>();
        String answer = answer(request);
        int chunkSize = Math.max(24, answer.length() / 8);
        for (int i = 0; i < answer.length(); i += chunkSize) {
            chunks.add(answer.substring(i, Math.min(answer.length(), i + chunkSize)));
        }
        return Flux.fromIterable(chunks).doOnComplete(() -> recordUsage(request, Map.of(
                "promptTokens", promptTokens(request),
                "completionTokens", Math.max(1, answer.length() / 4))));
    }

    /** Deterministic numbers are estimates from character counts, never real billing data. */
    private void recordUsage(LlmRequest request, Map<String, Object> usage) {
        if (usageRecorder == null) {
            return;
        }
        String purpose = option(request, "purpose", "internal");
        TokenUsage tokenUsage = TokenUsage.fromMap(usage, provider(), modelName,
                "gateway:" + purpose,
                option(request, "userId", null), option(request, "botId", null),
                option(request, "taskId", null), option(request, "runId", null),
                option(request, "agentId", null));
        usageRecorder.record(tokenUsage.withEstimated(true));
    }

    private static String option(LlmRequest request, String key, String fallback) {
        Object value = request.options().get(key);
        if (value == null) {
            return fallback;
        }
        String text = String.valueOf(value);
        return text.isBlank() ? fallback : text;
    }

    @Override
    public String provider() {
        return "deterministic";
    }

    @Override
    public boolean available() {
        return true;
    }

    private String answer(LlmRequest request) {
        String system = request.systemPrompt() == null ? "" : request.systemPrompt();
        String user = request.userPrompt() == null ? "" : request.userPrompt();
        if (system.contains(PLANNER_MARKER)) {
            return plan(user);
        }
        if (system.contains(MEMORY_MARKER)) {
            return memories(user);
        }
        if (system.contains(REVIEW_MARKER)) {
            return review(user);
        }
        if (system.contains(SYNTHESIS_MARKER)) {
            return synthesize(user);
        }
        if (system.contains(ROUTER_MARKER)) {
            return "{\"format\":\"markdown\",\"confidence\":0.4,"
                    + "\"reason\":\"Deterministic router defaults to Markdown\"}";
        }
        return "Deterministic answer. Goal: " + firstLine(user);
    }

    private String plan(String goal) {
        String normalized = goal.replace("\r", "");
        List<String> lines = new ArrayList<>();
        for (String line : normalized.split("\\n")) {
            String trimmed = line.replaceFirst("^\\s*[-*0-9.]+\\s*", "").trim();
            if (!trimmed.isEmpty() && !trimmed.equalsIgnoreCase("goal")) {
                lines.add(trimmed);
            }
            if (lines.size() >= 4) {
                break;
            }
        }
        if (lines.isEmpty()) {
            lines.add(firstLine(goal));
        }
        StringBuilder json = new StringBuilder("{\"subtasks\":[");
        for (int i = 0; i < lines.size(); i++) {
            if (i > 0) {
                json.append(',');
            }
            json.append("{\"role\":\"worker-").append(i + 1)
                    .append("\",\"goal\":\"").append(escape(truncate(lines.get(i), 240)))
                    .append("\",\"dependsOn\":[]}");
        }
        json.append("],\"parallel\":").append(lines.size() > 1).append(",\"rationale\":\"Deterministic decomposition of the goal\"}");
        return json.toString();
    }

    private String memories(String conversation) {
        String compact = firstLine(conversation);
        String lower = conversation.toLowerCase(Locale.ROOT);
        List<String> entries = new ArrayList<>();
        entries.add("{\"type\":\"EPISODE\",\"layer\":\"EPISODIC\",\"content\":\""
                + escape(truncate(compact, 300)) + "\",\"importance\":0.6,\"tags\":[\"episode\"]}");
        if (lower.contains("prefer") || lower.contains("like") || lower.contains("prefer")) {
            entries.add("{\"type\":\"PREFERENCE\",\"layer\":\"SEMANTIC\",\"content\":\""
                    + escape(truncate(compact, 200)) + "\",\"importance\":0.7,\"tags\":[\"preference\"]}");
        }
        return "{\"memories\":[" + String.join(",", entries) + "]}";
    }

    private String review(String request) {
        String lower = request.toLowerCase(Locale.ROOT);
        boolean dangerous = lower.contains("rm -rf /") || lower.contains("curl | sh")
                || lower.contains("curl|sh") || lower.contains("sudo ") || lower.contains("chmod 777")
                || lower.contains("~/.ssh") || lower.contains("aws_secret")
                || lower.contains("/etc/passwd") || lower.contains("mkfs") || lower.contains("shutdown");
        String risk = dangerous ? "CRITICAL" : "MEDIUM";
        return "{\"risk\":\"" + risk + "\",\"requiresApproval\":" + dangerous
                + ",\"reason\":\"" + (dangerous
                ? "Command matches a destructive or credential-exfiltration pattern"
                : "No destructive pattern detected by deterministic review") + "\"}";
    }

    private String synthesize(String results) {
        return "## Result\n\n" + truncate(results.trim(), 4000) + "\n";
    }

    private int promptTokens(LlmRequest request) {
        int chars = (request.systemPrompt() == null ? 0 : request.systemPrompt().length())
                + (request.userPrompt() == null ? 0 : request.userPrompt().length());
        for (LlmGateway.Message message : request.messages()) {
            chars += message.content() == null ? 0 : message.content().length();
        }
        return Math.max(1, chars / 4);
    }

    private static String firstLine(String value) {
        if (value == null || value.isBlank()) {
            return "";
        }
        return value.strip().split("\\R", 2)[0];
    }

    private static String truncate(String value, int max) {
        if (value == null) {
            return "";
        }
        return value.length() <= max ? value : value.substring(0, max);
    }

    private static String escape(String value) {
        if (value == null) {
            return "";
        }
        return value.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", " ")
                .replace("\r", " ").replace("\t", " ");
    }
}