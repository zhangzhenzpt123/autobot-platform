package com.example.grokbot.deliverable.ensemble;

import java.util.List;
import reactor.core.publisher.Mono;

/** Starts and queries multi-bot collaboration runs that aggregate into one final deliverable. */
public interface EnsembleService {

    Mono<EnsembleRun> start(String userId, StartEnsembleCommand command);

    Mono<EnsembleRun> get(String userId, String ensembleId);

    Mono<List<EnsembleRun>> list(String userId, int limit);

    /** Request to run several bots over the same prompt and aggregate their outputs. */
    record StartEnsembleCommand(
            String prompt,
            String title,
            List<String> botIds,
            List<String> formats,
            String mode,
            String aggregationFormat) {

        public StartEnsembleCommand {
            botIds = botIds == null ? List.of() : List.copyOf(botIds);
            formats = formats == null ? List.of() : List.copyOf(formats);
            mode = mode == null || mode.isBlank() ? "parallel" : mode.trim().toLowerCase();
            aggregationFormat = aggregationFormat == null || aggregationFormat.isBlank()
                    ? "markdown" : aggregationFormat.trim().toLowerCase();
        }
    }
}
