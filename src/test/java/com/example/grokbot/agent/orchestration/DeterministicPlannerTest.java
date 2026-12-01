package com.example.grokbot.agent.orchestration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.junit.jupiter.api.Test;

class DeterministicPlannerTest {

    @Test
    void decomposesGoalByLinesAndMarkers() {
        OrchestrationPlan plan = DeterministicPlanner.plan(
                "1. research the topic\n- draft the summary\n* verify the citations");

        assertEquals(3, plan.subtasks().size());
        assertEquals("research the topic", plan.subtasks().get(0).goal());
        assertEquals("draft the summary", plan.subtasks().get(1).goal());
        assertEquals("verify the citations", plan.subtasks().get(2).goal());
        assertTrue(plan.parallel());
    }

    @Test
    void singleLineGoalBecomesOneSubtask() {
        OrchestrationPlan plan = DeterministicPlanner.plan("Write a launch email");
        assertEquals(1, plan.subtasks().size());
        assertEquals("Write a launch email", plan.subtasks().get(0).goal());
        assertFalse(plan.parallel());
    }

    @Test
    void parsesModelJsonPlan() {
        String json = "{\"subtasks\":[{\"role\":\"researcher\",\"goal\":\"find sources\","
                + "\"dependsOn\":[]},{\"role\":\"writer\",\"goal\":\"write summary\","
                + "\"dependsOn\":[0]}],\"parallel\":true,\"rationale\":\"split\"}";
        OrchestrationPlan plan = DeterministicPlanner.parse(json, "goal");

        assertEquals(2, plan.subtasks().size());
        assertEquals("researcher", plan.subtasks().get(0).role());
        assertEquals("find sources", plan.subtasks().get(0).goal());
        assertEquals(List.of(0), plan.subtasks().get(1).dependsOn());
        assertTrue(plan.parallel());
        assertEquals("split", plan.rationale());
    }

    @Test
    void malformedJsonFallsBackToLineDecomposition() {
        OrchestrationPlan plan = DeterministicPlanner.parse("not-json", "line one\nline two");
        assertEquals(2, plan.subtasks().size());
    }

    @Test
    void emptyPlanFallsBackToSingleSubtask() {
        OrchestrationPlan plan = DeterministicPlanner.parse("{\"subtasks\":[]}", "do the thing");
        assertEquals(1, plan.subtasks().size());
        assertTrue(DeterministicPlanner.render(plan).contains("do the thing"));
    }
}
