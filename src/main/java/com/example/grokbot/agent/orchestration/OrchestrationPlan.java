package com.example.grokbot.agent.orchestration;

import java.util.List;

/** Planning result of the brain agent: ordered subtasks that can be delegated to workers. */
public record OrchestrationPlan(List<Subtask> subtasks, boolean parallel, String rationale) {

    public OrchestrationPlan {
        subtasks = subtasks == null ? List.of() : List.copyOf(subtasks);
        rationale = rationale == null ? "" : rationale;
    }

    public static OrchestrationPlan empty(String rationale) {
        return new OrchestrationPlan(List.of(), false, rationale);
    }

    public boolean isEmpty() {
        return subtasks.isEmpty();
    }

    /** One delegated unit of work. */
    public record Subtask(String role, String goal, List<Integer> dependsOn) {

        public Subtask {
            role = role == null || role.isBlank() ? "worker" : role;
            goal = goal == null ? "" : goal;
            dependsOn = dependsOn == null ? List.of() : List.copyOf(dependsOn);
        }

        public static Subtask of(String role, String goal) {
            return new Subtask(role, goal, List.of());
        }
    }
}
