package com.example.grokbot.deliverable;

import java.util.List;
import java.util.Map;
import reactor.core.publisher.Mono;

/** Generates and persists deliverable artifacts (HTML / Markdown / draw.io / Excalidraw). */
public interface DeliverableService {

    /** Generate a deliverable and persist it as an artifact (idempotent for an existing task/format pair). */
    Mono<DeliverableResult> generate(DeliverableRequest request);

    /** Generate the deliverable for a completed built-in bot task. */
    Mono<DeliverableResult> generateForTask(String userId, String botId, String taskId,
            String title, String content);

    /**
     * Generate the deliverable for a completed built-in bot task with presentation options
     * (for example {@code pptTemplate}/{@code pptTheme}) propagated from the task context.
     */
    default Mono<DeliverableResult> generateForTask(String userId, String botId, String taskId,
            String title, String content, Map<String, Object> metadata) {
        return generateForTask(userId, botId, taskId, title, content);
    }

    /** Format descriptors plus the tenant's built-in bot ids. */
    Mono<List<DeliverableFormatDescriptor>> formats(String userId);
}
