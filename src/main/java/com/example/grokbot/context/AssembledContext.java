package com.example.grokbot.context;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Result of one prompt assembly. {@code text} is what {@code AgentRuntimeSupport#userPrompt} injects
 * as the {@code Context:} block; {@code metrics} is persisted on the run for observability.
 */
public record AssembledContext(String text, Map<String, Integer> sectionTokens, int totalTokens,
        int budgetTokens, Map<String, Object> statistics) {

    public AssembledContext {
        text = text == null ? "" : text;
        sectionTokens = sectionTokens == null ? Map.of() : Map.copyOf(sectionTokens);
        statistics = statistics == null ? Map.of() : Map.copyOf(statistics);
    }

    public static AssembledContext empty() {
        return new AssembledContext("", Map.of(), 0, 0, Map.of());
    }

    public boolean isEmpty() {
        return text.isBlank();
    }

    /** Run/task metadata view (all values JSON friendly). */
    public Map<String, Object> metrics() {
        Map<String, Object> metrics = new LinkedHashMap<>();
        metrics.put("contextTokens", totalTokens);
        metrics.put("contextBudgetTokens", budgetTokens);
        sectionTokens.forEach((section, tokens) -> metrics.put(section + "Tokens", tokens));
        metrics.putAll(statistics);
        return metrics;
    }
}
