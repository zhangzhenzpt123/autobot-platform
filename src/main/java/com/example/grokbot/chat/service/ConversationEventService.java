package com.example.grokbot.chat.service;

import com.example.grokbot.agent.domain.AgentTask;
import com.example.grokbot.chat.ChatService;
import com.example.grokbot.common.util.Texts;
import com.example.grokbot.event.EventPayloadKeys;
import com.example.grokbot.event.PlatformEventService;
import com.example.grokbot.event.PlatformEventStore;
import com.example.grokbot.event.domain.PlatformEvent;
import com.example.grokbot.task.TaskService;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

/**
 * Conversation-scoped SSE projection.
 *
 * <p>The platform event log is task/user oriented: one conversation can own several tasks (group
 * chats, brain delegation), therefore it can carry several bot strands. A subscription first
 * replays the per-task history of the conversation (ordered by global sequence) and then follows
 * the user event stream, keeping only events whose task belongs to the conversation. The task to
 * conversation mapping is cached for the lifetime of the subscription, so a high-volume token/text
 * stream performs at most one lookup per task.
 */
@Service
public class ConversationEventService {

    private static final int READ_BATCH = 1000;

    private final ChatService chats;
    private final TaskService tasks;
    private final PlatformEventService events;
    private final PlatformEventStore store;

    public ConversationEventService(ChatService chats, TaskService tasks,
            PlatformEventService events, PlatformEventStore store) {
        this.chats = chats;
        this.tasks = tasks;
        this.events = events;
        this.store = store;
    }

    /** Replays history from {@code lastEventId} then keeps the connection open for all bots. */
    public Flux<PlatformEvent> stream(String userId, String conversationId, String lastEventId) {
        return validate(userId, conversationId)
                .thenMany(streamValidated(userId, conversationId, lastEventId));
    }

    /** Tenant ownership check; callers stream only after this completes. */
    public Mono<Void> validate(String userId, String conversationId) {
        return chats.getConversation(userId, conversationId).then();
    }

    /**
     * Same projection as {@link #stream}, for callers that already validated the conversation
     * (e.g. the SSE controller needs to flush a keep-alive comment only after auth).
     */
    public Flux<PlatformEvent> streamValidated(String userId, String conversationId,
            String lastEventId) {
        long after = parseSequence(lastEventId);
        return Flux.defer(() -> replayAndFollow(userId, conversationId, after));
    }

    private Flux<PlatformEvent> replayAndFollow(String userId, String conversationId, long after) {
        return tasks.listByConversation(userId, conversationId)
                .flatMapMany(conversationTasks -> {
                    Map<String, String> taskConversations = new ConcurrentHashMap<>();
                    conversationTasks.forEach(task -> taskConversations.put(task.taskId(),
                            conversationId));
                    Flux<PlatformEvent> history = Flux.fromIterable(conversationTasks)
                            .flatMap(task -> taskHistory(task.taskId(), after))
                            .sort(Comparator.comparingLong(PlatformEvent::sequence));
                    return history.collectList().flatMapMany(items -> {
                        long cursor = items.isEmpty() ? after
                                : Math.max(after, items.get(items.size() - 1).sequence());
                        Flux<PlatformEvent> live = events
                                .streamUser(userId, cursor > 0 ? String.valueOf(cursor) : null)
                                .filterWhen(event -> belongsToConversation(userId, conversationId,
                                        event, taskConversations), 1);
                        return Flux.fromIterable(items).concatWith(live);
                    });
                });
    }

    private Flux<PlatformEvent> taskHistory(String taskId, long after) {
        return store.readAfterTaskSequence(taskId, after, READ_BATCH)
                .collectList()
                .flatMapMany(batch -> {
                    if (batch.size() < READ_BATCH) {
                        return Flux.fromIterable(batch);
                    }
                    long next = batch.get(batch.size() - 1).sequence();
                    return Flux.fromIterable(batch).concatWith(taskHistory(taskId, next));
                });
    }

    private static long parseSequence(String lastEventId) {
        if (Texts.isBlank(lastEventId)) {
            return 0L;
        }
        try {
            return Long.parseLong(lastEventId.trim());
        } catch (NumberFormatException ignored) {
            return 0L;
        }
    }

    private Mono<Boolean> belongsToConversation(String userId, String conversationId,
            PlatformEvent event, Map<String, String> taskConversations) {
        String fromPayload = conversationIdFromPayload(event);
        if (fromPayload != null) {
            if (!Texts.isBlank(event.taskId())) {
                taskConversations.put(event.taskId(), fromPayload);
            }
            return Mono.just(conversationId.equals(fromPayload));
        }
        String taskId = event.taskId();
        if (Texts.isBlank(taskId)) {
            return Mono.just(false);
        }
        String cached = taskConversations.get(taskId);
        if (cached != null) {
            return Mono.just(conversationId.equals(cached));
        }
        return tasks.get(userId, taskId)
                .map(task -> {
                    String resolved = conversationIdOf(task);
                    taskConversations.put(taskId, resolved == null ? "" : resolved);
                    return conversationId.equals(resolved);
                })
                .defaultIfEmpty(false)
                .onErrorResume(error -> {
                    taskConversations.put(taskId, "");
                    return Mono.just(false);
                });
    }

    private static String conversationIdFromPayload(PlatformEvent event) {
        if (event == null || event.payload() == null) {
            return null;
        }
        Object value = event.payload().get(EventPayloadKeys.CONVERSATION_ID);
        return value == null || String.valueOf(value).isBlank() ? null : String.valueOf(value);
    }

    private static String conversationIdOf(AgentTask task) {
        if (task == null) {
            return null;
        }
        if (!Texts.isBlank(task.conversationId())) {
            return task.conversationId();
        }
        Object value = task.context().get(EventPayloadKeys.CONVERSATION_ID);
        return value == null || String.valueOf(value).isBlank() ? null : String.valueOf(value);
    }
}
