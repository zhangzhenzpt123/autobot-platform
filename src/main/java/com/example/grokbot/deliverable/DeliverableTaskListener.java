package com.example.grokbot.deliverable;

import com.example.grokbot.common.enums.PlatformEventType;
import com.example.grokbot.common.util.Texts;
import com.example.grokbot.event.EventPayloadKeys;
import com.example.grokbot.agent.domain.AgentTask;
import com.example.grokbot.event.domain.PlatformEvent;
import com.example.grokbot.task.TaskService;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;

/**
 * Generates the deliverable artifact automatically when a built-in deliverable bot task completes.
 * Runs off the event loop, is idempotent per (task, format), and never breaks the event pipeline.
 */
@Component
public class DeliverableTaskListener {

    private static final Logger log = LoggerFactory.getLogger(DeliverableTaskListener.class);

    private static final List<String> PRESENTATION_OPTION_KEYS = List.of(
            "pptTemplate", "pptTheme", "pptAccent", "pptIcons", "pptIllustrations", "pptAssets");

    private final DeliverableService deliverableService;
    private final TaskService taskService;

    public DeliverableTaskListener(DeliverableService deliverableService,
            TaskService taskService) {
        this.deliverableService = deliverableService;
        this.taskService = taskService;
    }

    @EventListener
    public void onPlatformEvent(PlatformEvent event) {
        if (event.eventType() != PlatformEventType.TASK_COMPLETED) {
            return;
        }
        Map<String, Object> payload = event.payload();
        if (payload.get(EventPayloadKeys.AI_EDIT_TARGET_ARTIFACT_ID) != null) {
            // AI edit runs are versioned onto the existing artifact by the AI edit service.
            return;
        }
        String botId = asString(payload.get(EventPayloadKeys.BOT_ID));
        String taskId = asString(payload.get(EventPayloadKeys.TASK_ID));
        if (taskId == null || taskId.isBlank()) {
            taskId = event.taskId();
        }
        if (botId == null || botId.isBlank() || event.userId() == null) {
            return;
        }
        String title = asString(payload.getOrDefault(EventPayloadKeys.ORIGINAL_PROMPT,
                payload.get(EventPayloadKeys.GOAL)));
        String content = asString(payload.getOrDefault(EventPayloadKeys.RESULT,
                payload.get(EventPayloadKeys.RESULT_SUMMARY)));
        if (Texts.isBlank(content)) {
            content = title;
        }
        String finalTaskId = taskId;
        String finalContent = content;
        Mono<Map<String, Object>> options = Texts.isBlank(finalTaskId)
                ? Mono.just(Map.of())
                : taskService.get(event.userId(), finalTaskId)
                        .map(this::presentationOptions)
                        .onErrorResume(error -> {
                            log.debug("Unable to load task context for {}: {}", finalTaskId,
                                    error.toString());
                            return Mono.just(Map.of());
                        });
        options.flatMap(metadata -> deliverableService.generateForTask(event.userId(), botId,
                        finalTaskId, title, finalContent, metadata))
                .subscribeOn(Schedulers.boundedElastic())
                .subscribe(result -> log.info("Deliverable {} generated for completed task {}",
                                result.artifactId(), finalTaskId),
                        error -> log.warn("Unable to generate deliverable for task {}: {}",
                                finalTaskId, error.toString()));
    }

    private Map<String, Object> presentationOptions(AgentTask task) {
        Map<String, Object> metadata = new LinkedHashMap<>();
        if (task == null || task.context() == null) {
            return metadata;
        }
        for (String key : PRESENTATION_OPTION_KEYS) {
            Object value = task.context().get(key);
            if (value != null) {
                metadata.put(key, value);
            }
        }
        Object nested = task.context().get("ppt");
        if (nested instanceof Map<?, ?> map) {
            metadata.put("ppt", map);
        }
        return metadata;
    }

    private String asString(Object value) {
        return value == null ? null : String.valueOf(value);
    }
}