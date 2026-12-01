package com.example.grokbot.brain;

import java.util.List;

/** Brain Bot's coordination plan: decomposition, participant formats, mode and final format. */
public record BrainPlan(
        String summary,
        String mode,
        List<String> formats,
        String aggregationFormat,
        List<BrainStep> steps,
        boolean usedModel) {

    public BrainPlan {
        formats = formats == null ? List.of() : List.copyOf(formats);
        steps = steps == null ? List.of() : List.copyOf(steps);
        mode = mode == null ? "parallel" : mode;
        aggregationFormat = aggregationFormat == null ? "html" : aggregationFormat;
    }
}
