package com.example.grokbot.interfaces.http.dto;

import com.example.grokbot.skill.SkillDraftService;
import java.util.List;
import java.util.Map;

/** HTTP request to draft a skill from a recorded demonstration. */
public record DraftSkillRequest(
        String name,
        String description,
        List<Step> steps,
        List<String> rules,
        List<String> requiredTools,
        Map<String, Object> inputSchema) {

    public record Step(String action, String selector, String value, String note) {
    }

    public SkillDraftService.DraftCommand toCommand(String userId) {
        List<SkillDraftService.DemonstrationStep> converted = steps == null ? List.of()
                : steps.stream()
                        .map(step -> new SkillDraftService.DemonstrationStep(
                                step.action(), step.selector(), step.value(), step.note()))
                        .toList();
        return new SkillDraftService.DraftCommand(userId, name, description, converted, rules,
                requiredTools, inputSchema);
    }
}
