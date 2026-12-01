package com.example.grokbot.memory.extraction;

import com.example.grokbot.common.enums.PlatformEventType;
import com.example.grokbot.event.EventPayloadKeys;
import com.example.grokbot.event.PlatformEventService;
import com.example.grokbot.event.domain.PlatformEvent;
import com.example.grokbot.memory.MemoryExtractionService;
import java.util.LinkedHashMap;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import reactor.core.scheduler.Schedulers;

/**
 * Bridges platform events to the async extraction queue. {@code PlatformEventServiceImpl} mirrors
 * every persisted platform event as a Spring application event, so the task runtime can request
 * memory extraction by emitting {@code MEMORY_EXTRACT_REQUESTED} without ever blocking SSE: this
 * listener only persists a job on the bounded elastic scheduler.
 */
@Component
public class MemoryExtractionEventListener {

    private static final Logger log = LoggerFactory.getLogger(MemoryExtractionEventListener.class);

    private final MemoryExtractionService extractionService;

    public MemoryExtractionEventListener(MemoryExtractionService extractionService) {
        this.extractionService = extractionService;
    }

    @EventListener
    public void onPlatformEvent(PlatformEvent event) {
        if (event == null || event.eventType() != PlatformEventType.MEMORY_EXTRACT_REQUESTED) {
            return;
        }
        try {
            extractionService.submit(toRequest(event))
                    .subscribeOn(Schedulers.boundedElastic())
                    .subscribe(unused -> {
                    }, error -> log.warn("Failed to submit memory extraction job for event {}: {}",
                            event.eventId(), error.toString()));
        } catch (RuntimeException error) {
            log.warn("Failed to submit memory extraction job for event {}: {}", event.eventId(),
                    error.toString());
        }
    }

    /** Events emitted by another service through this interface can also be routed directly. */
    public void onRequested(String userId, String botId, String conversationId, String taskId,
            String goal, String result, Map<String, Object> metadata) {
        extractionService.submit(new MemoryExtractionService.MemoryExtractionRequest(userId, botId,
                        conversationId, taskId, goal, result, metadata))
                .subscribeOn(Schedulers.boundedElastic())
                .subscribe(unused -> {
                }, error -> log.warn("Failed to submit memory extraction job: {}", error.toString()));
    }

    private MemoryExtractionService.MemoryExtractionRequest toRequest(PlatformEvent event) {
        Map<String, Object> payload = event.payload();
        String userId = firstNonBlank(asString(payload.get(EventPayloadKeys.USER_ID)), event.userId());
        String botId = firstNonBlank(asString(payload.get(EventPayloadKeys.BOT_ID)), event.botId());
        String conversationId = firstNonBlank(
                asString(payload.get(EventPayloadKeys.CONVERSATION_ID)), null);
        String taskId = firstNonBlank(asString(payload.get(EventPayloadKeys.TASK_ID)), event.taskId());
        String goal = firstNonBlank(asString(payload.get(EventPayloadKeys.GOAL)), "");
        String result = firstNonBlank(asString(payload.get(EventPayloadKeys.RESULT)),
                firstNonBlank(asString(payload.get(EventPayloadKeys.RESULT_SUMMARY)), ""));
        Map<String, Object> metadata = new LinkedHashMap<>();
        metadata.put("eventId", event.eventId());
        metadata.put("source", "platform-event");
        if (payload.containsKey(EventPayloadKeys.RUN_ID)) {
            metadata.put(EventPayloadKeys.RUN_ID, payload.get(EventPayloadKeys.RUN_ID));
        }
        if (payload.containsKey(EventPayloadKeys.AGENT_ID)) {
            metadata.put(EventPayloadKeys.AGENT_ID, payload.get(EventPayloadKeys.AGENT_ID));
        }
        return new MemoryExtractionService.MemoryExtractionRequest(userId, botId, conversationId, taskId,
                goal, result, metadata);
    }

    private static String asString(Object value) {
        return value == null ? null : String.valueOf(value);
    }

    private static String firstNonBlank(String first, String second) {
        return first != null && !first.isBlank() ? first : second;
    }
}
