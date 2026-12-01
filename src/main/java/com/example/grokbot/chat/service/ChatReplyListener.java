package com.example.grokbot.chat.service;

import com.example.grokbot.chat.ChatService;
import com.example.grokbot.common.enums.PlatformEventType;
import com.example.grokbot.common.util.Texts;
import com.example.grokbot.context.ConversationSummaryService;
import com.example.grokbot.context.WorkingMemoryRecorder;
import com.example.grokbot.event.EventPayloadKeys;
import com.example.grokbot.event.domain.PlatformEvent;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;

/**
 * Persists the assistant reply when a chat-originated task terminates. Runs off the event loop and
 * is idempotent per (task, assistant) so retries never duplicate replies. After the reply is saved
 * it also updates L1 working memory and schedules the rolling conversation summary.
 */
@Component
public class ChatReplyListener {

    private static final Logger log = LoggerFactory.getLogger(ChatReplyListener.class);

    private final ChatService chatService;
    private final ObjectProvider<WorkingMemoryRecorder> workingMemoryRecorder;
    private final ObjectProvider<ConversationSummaryService> conversationSummaries;

    public ChatReplyListener(ChatService chatService,
            ObjectProvider<WorkingMemoryRecorder> workingMemoryRecorder,
            ObjectProvider<ConversationSummaryService> conversationSummaries) {
        this.chatService = chatService;
        this.workingMemoryRecorder = workingMemoryRecorder;
        this.conversationSummaries = conversationSummaries;
    }

    @EventListener
    public void onPlatformEvent(PlatformEvent event) {
        if (event.eventType() != PlatformEventType.TASK_COMPLETED
                && event.eventType() != PlatformEventType.TASK_FAILED
                && event.eventType() != PlatformEventType.TASK_CANCELLED) {
            return;
        }
        Map<String, Object> payload = event.payload();
        String conversationId = asString(payload.get(EventPayloadKeys.CONVERSATION_ID));
        if (conversationId == null || conversationId.isBlank()) {
            return;
        }
        String content;
        if (event.eventType() == PlatformEventType.TASK_COMPLETED) {
            content = asString(payload.getOrDefault(EventPayloadKeys.RESULT_SUMMARY,
                    payload.getOrDefault(EventPayloadKeys.RESULT, "Task completed.")));
        } else if (event.eventType() == PlatformEventType.TASK_FAILED) {
            content = "Task failed: " + asString(payload.getOrDefault(EventPayloadKeys.ERROR, "unknown error"));
        } else {
            content = "Task cancelled.";
        }
        String reply = content == null ? "" : content;
        chatService.appendAssistantMessage(event.userId(), event.botId(), conversationId,
                        event.taskId(), reply)
                .flatMap(message -> remember(event, payload, conversationId, reply)
                        .thenReturn(message))
                .doOnNext(message -> refreshSummary(event, conversationId))
                .subscribeOn(Schedulers.boundedElastic())
                .subscribe(ignored -> { }, error -> log.warn("Unable to persist assistant reply", error));
    }

    private Mono<Void> remember(PlatformEvent event, Map<String, Object> payload,
            String conversationId, String reply) {
        WorkingMemoryRecorder recorder = workingMemoryRecorder == null ? null
                : workingMemoryRecorder.getIfAvailable();
        if (recorder == null) {
            return Mono.empty();
        }
        String originalPrompt = asString(payload.get(EventPayloadKeys.ORIGINAL_PROMPT));
        if (Texts.isBlank(originalPrompt)) {
            originalPrompt = asString(payload.get(EventPayloadKeys.GOAL));
        }
        Mono<Void> assistant = recorder.recordAssistantMessage(event.userId(), event.botId(),
                conversationId, event.taskId(), reply);
        if (event.eventType() != PlatformEventType.TASK_COMPLETED) {
            return assistant;
        }
        String result = asString(payload.get(EventPayloadKeys.RESULT_SUMMARY));
        Mono<Void> outcome = recorder.recordTaskOutcome(event.userId(), event.botId(),
                conversationId, event.taskId(), originalPrompt, result);
        return assistant.then(outcome);
    }

    private void refreshSummary(PlatformEvent event, String conversationId) {
        ConversationSummaryService service = conversationSummaries == null ? null
                : conversationSummaries.getIfAvailable();
        if (service == null) {
            return;
        }
        service.refreshAsync(event.userId(), event.botId(), conversationId);
    }

    private String asString(Object value) {
        return value == null ? null : String.valueOf(value);
    }
}
