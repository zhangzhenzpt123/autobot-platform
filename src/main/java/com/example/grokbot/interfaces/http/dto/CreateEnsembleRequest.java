package com.example.grokbot.interfaces.http.dto;

import com.example.grokbot.deliverable.ensemble.EnsembleService;
import java.util.List;

/** Request to run several bots over one prompt and aggregate their outputs. */
public record CreateEnsembleRequest(
        String prompt,
        String title,
        List<String> botIds,
        List<String> formats,
        String mode,
        String aggregationFormat) {

    public EnsembleService.StartEnsembleCommand toCommand() {
        return new EnsembleService.StartEnsembleCommand(prompt, title, botIds, formats, mode,
                aggregationFormat);
    }
}
