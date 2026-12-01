package com.example.grokbot.brain;

import java.util.List;
import reactor.core.publisher.Mono;

/** Brain Bot orchestration: plan → route/delegate → aggregate → final deliverable. */
public interface BrainService {

    Mono<BrainRunView> start(String userId, BrainCommand command);

    Mono<BrainRunView> get(String userId, String brainRunId);

    Mono<List<BrainRunView>> list(String userId, int limit);

    record BrainCommand(
            String prompt,
            String title,
            String mode,
            String aggregationFormat,
            List<String> formats,
            List<String> attachmentIds,
            String knowledgeBaseId) {

        public BrainCommand(String prompt, String title, String mode,
                String aggregationFormat, List<String> formats) {
            this(prompt, title, mode, aggregationFormat, formats, List.of(), null);
        }

        public BrainCommand(String prompt, String title, String mode,
                String aggregationFormat, List<String> formats, List<String> attachmentIds) {
            this(prompt, title, mode, aggregationFormat, formats, attachmentIds, null);
        }

        public BrainCommand {
            formats = formats == null ? List.of() : List.copyOf(formats);
            attachmentIds = attachmentIds == null ? List.of() : List.copyOf(attachmentIds);
        }
    }
}