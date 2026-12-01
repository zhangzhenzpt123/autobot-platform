package com.example.grokbot.agent.orchestration;

import com.example.grokbot.agent.runtime.impl.AgentRuntimeSupport;
import com.example.grokbot.common.util.Texts;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Deterministic plan builder and parser used by the brain agent.
 *
 * <p>It understands the JSON document produced by the platform planner prompt
 * ({@code {"subtasks":[{"role","goal","dependsOn"}],"parallel","rationale"}}) and falls back to a
 * line based decomposition when the model output is missing or malformed. Never throws.
 */
public final class DeterministicPlanner {

    private static final int MAX_SUBTASKS = 8;

    private DeterministicPlanner() {
    }

    /** Decomposes a goal by lines and list markers into independent subtasks. */
    public static OrchestrationPlan plan(String goal) {
        List<OrchestrationPlan.Subtask> subtasks = new ArrayList<>();
        for (String rawLine : Texts.splitLines(goal)) {
            String line = stripMarkers(rawLine);
            if (line.isEmpty()) {
                continue;
            }
            subtasks.add(OrchestrationPlan.Subtask.of("worker-" + (subtasks.size() + 1), line));
            if (subtasks.size() >= MAX_SUBTASKS) {
                break;
            }
        }
        if (subtasks.isEmpty()) {
            String single = AgentRuntimeSupport.firstLine(goal);
            subtasks.add(OrchestrationPlan.Subtask.of("worker-1",
                    single.isBlank() ? "Execute the goal." : single));
        }
        return new OrchestrationPlan(subtasks, subtasks.size() > 1,
                "Deterministic line based decomposition of the goal");
    }

    /** Parses a plan JSON document, falling back to {@link #plan(String)} on any problem. */
    public static OrchestrationPlan parse(String json, String goal) {
        if (Texts.isBlank(json)) {
            return plan(goal);
        }
        try {
            Map<String, Object> root = AgentRuntimeSupport.parseObject(json);
            Object rawSubtasks = root.get("subtasks");
            if (!(rawSubtasks instanceof List<?> list) || list.isEmpty()) {
                return plan(goal);
            }
            List<OrchestrationPlan.Subtask> subtasks = new ArrayList<>();
            for (Object entry : list) {
                if (!(entry instanceof Map<?, ?> map)) {
                    continue;
                }
                Object goalValue = map.get("goal");
                if (goalValue == null || String.valueOf(goalValue).isBlank()) {
                    continue;
                }
                Object roleValue = map.get("role");
                subtasks.add(new OrchestrationPlan.Subtask(
                        roleValue == null ? "worker-" + (subtasks.size() + 1)
                                : String.valueOf(roleValue),
                        String.valueOf(goalValue),
                        dependsOn(map.get("dependsOn"))));
                if (subtasks.size() >= MAX_SUBTASKS) {
                    break;
                }
            }
            if (subtasks.isEmpty()) {
                return plan(goal);
            }
            boolean parallel = AgentRuntimeSupport.truthy(root.get("parallel"));
            Object rationale = root.get("rationale");
            return new OrchestrationPlan(subtasks, parallel,
                    rationale == null ? "Model supplied plan" : String.valueOf(rationale));
        } catch (RuntimeException ex) {
            return plan(goal);
        }
    }

    private static List<Integer> dependsOn(Object value) {
        if (!(value instanceof List<?> list)) {
            return List.of();
        }
        List<Integer> result = new ArrayList<>();
        for (Object entry : list) {
            if (entry instanceof Number number) {
                result.add(number.intValue());
            } else if (entry != null) {
                try {
                    result.add(Integer.parseInt(String.valueOf(entry)));
                } catch (NumberFormatException ignored) {
                    // skip unparsable dependency indices
                }
            }
        }
        return result;
    }

    private static String stripMarkers(String rawLine) {
        String line = rawLine.strip();
        line = line.replaceFirst("^#{1,6}\\s*", "");
        line = line.replaceFirst("^[-*+\\u2022]\\s+", "");
        line = line.replaceFirst("^\\d+[.)]\\s+", "");
        line = line.replaceFirst("(?i)^(step|步骤)\\s*\\d+\\s*[:：-]?\\s*", "");
        return line.strip();
    }

    /** Render a plan as stable Markdown (used in summaries and tests). */
    public static String render(OrchestrationPlan plan) {
        StringBuilder markdown = new StringBuilder();
        markdown.append("## Plan\n");
        int index = 1;
        for (OrchestrationPlan.Subtask subtask : plan.subtasks()) {
            markdown.append(index++).append(". ").append(subtask.role()).append(" -> ")
                    .append(Texts.truncate(subtask.goal(), 300)).append('\n');
        }
        if (!plan.rationale().isBlank()) {
            markdown.append('\n').append(plan.rationale()).append('\n');
        }
        return markdown.toString();
    }

    /** Utility used by tests to build a plan map without depending on JSON strings. */
    public static Map<String, Object> toMap(OrchestrationPlan plan) {
        Map<String, Object> root = new LinkedHashMap<>();
        List<Map<String, Object>> subtasks = new ArrayList<>();
        for (OrchestrationPlan.Subtask subtask : plan.subtasks()) {
            Map<String, Object> entry = new LinkedHashMap<>();
            entry.put("role", subtask.role());
            entry.put("goal", subtask.goal());
            entry.put("dependsOn", subtask.dependsOn());
            subtasks.add(entry);
        }
        root.put("subtasks", subtasks);
        root.put("parallel", plan.parallel());
        root.put("rationale", plan.rationale());
        return root;
    }
}
