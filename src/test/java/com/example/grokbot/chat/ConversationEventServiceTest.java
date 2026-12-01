package com.example.grokbot.chat;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.example.grokbot.agent.domain.AgentTask;
import com.example.grokbot.chat.domain.Conversation;
import com.example.grokbot.chat.domain.ConversationType;
import com.example.grokbot.chat.service.ConversationEventService;
import com.example.grokbot.common.enums.PlatformEventType;
import com.example.grokbot.common.enums.TaskPriority;
import com.example.grokbot.common.enums.TaskStatus;
import com.example.grokbot.common.error.NotFoundException;
import com.example.grokbot.event.EventPayloadKeys;
import com.example.grokbot.event.PlatformEventService;
import com.example.grokbot.event.PlatformEventStore;
import com.example.grokbot.event.domain.PlatformEvent;
import com.example.grokbot.task.TaskService;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;

class ConversationEventServiceTest {

    private static final Instant NOW = Instant.parse("2026-01-01T00:00:00Z");
    private static final String USER = "u1";
    private static final String CONVERSATION = "conv_1";

    private final ChatService chats = mock(ChatService.class);
    private final TaskService tasks = mock(TaskService.class);
    private final PlatformEventService events = mock(PlatformEventService.class);
    private final PlatformEventStore store = mock(PlatformEventStore.class);
    private final ConversationEventService service = new ConversationEventService(chats, tasks,
            events, store);

    @Test
    void replaysEveryBotTaskHistoryThenFollowsTheLiveStream() {
        AgentTask htmlTask = task("t1", "b1");
        AgentTask markdownTask = task("t2", "b2");
        when(chats.getConversation(USER, CONVERSATION))
                .thenReturn(Mono.just(conversation(CONVERSATION, USER)));
        when(tasks.listByConversation(USER, CONVERSATION))
                .thenReturn(Mono.just(List.of(htmlTask, markdownTask)));
        when(store.readAfterTaskSequence(eq("t1"), anyLong(), anyInt())).thenReturn(Flux.just(
                event("h1", 1, "t1", "b1", Map.of()),
                event("h3", 3, "t1", "b1", Map.of())));
        when(store.readAfterTaskSequence(eq("t2"), anyLong(), anyInt()))
                .thenReturn(Flux.just(event("h2", 2, "t2", "b2", Map.of())));
        when(events.streamUser(USER, "3")).thenReturn(Flux.just(
                event("l1", 4, "t2", "b2", Map.of()),
                event("l2", 5, "t3", "b3",
                        Map.of(EventPayloadKeys.CONVERSATION_ID, "conv_2"))));

        StepVerifier.create(service.stream(USER, CONVERSATION, null))
                .assertNext(event -> assertThat(event.eventId()).isEqualTo("h1"))
                .assertNext(event -> assertThat(event.eventId()).isEqualTo("h2"))
                .assertNext(event -> assertThat(event.eventId()).isEqualTo("h3"))
                .assertNext(event -> assertThat(event.eventId()).isEqualTo("l1"))
                .verifyComplete();

        // Existing tasks are pre-cached, so the live event of t2 needs no task lookup.
        verify(tasks, never()).get(USER, "t2");
        verify(tasks, never()).get(USER, "t1");
    }

    @Test
    void keepsEventsFromEveryBotTaskOfTheConversationWhenHistoryIsMissing() {
        when(chats.getConversation(USER, CONVERSATION))
                .thenReturn(Mono.just(conversation(CONVERSATION, USER)));
        when(tasks.listByConversation(USER, CONVERSATION)).thenReturn(Mono.just(List.of()));
        when(events.streamUser(USER, null)).thenReturn(Flux.just(
                event("e1", 1, "t1", "b1",
                        Map.of(EventPayloadKeys.CONVERSATION_ID, CONVERSATION)),
                event("e2", 2, "t2", "b2", Map.of()),
                event("e3", 3, "t2", "b2", Map.of()),
                event("e4", 4, "t3", "b3", Map.of()),
                event("e5", 5, "t4", "b4", Map.of())));
        when(tasks.get(USER, "t2"))
                .thenReturn(Mono.just(task("t2", "b2")));
        when(tasks.get(USER, "t3")).thenReturn(Mono.just(taskWithConversation("t3", "b3", "conv_2")));
        when(tasks.get(USER, "t4"))
                .thenReturn(Mono.error(new NotFoundException("task", "t4")));

        StepVerifier.create(service.stream(USER, CONVERSATION, null))
                .assertNext(event -> assertThat(event.eventId()).isEqualTo("e1"))
                .assertNext(event -> assertThat(event.eventId()).isEqualTo("e2"))
                .assertNext(event -> assertThat(event.eventId()).isEqualTo("e3"))
                .verifyComplete();

        // The second event of task t2 must reuse the cached task -> conversation mapping.
        verify(tasks, times(1)).get(USER, "t2");
    }

    @Test
    void rejectsUnknownConversationBeforeSubscribing() {
        when(chats.getConversation(USER, "conv_missing"))
                .thenReturn(Mono.error(new NotFoundException("conversation", "conv_missing")));

        StepVerifier.create(service.stream(USER, "conv_missing", null))
                .verifyError(NotFoundException.class);

        verify(tasks, never()).listByConversation(USER, "conv_missing");
        verify(events, never()).streamUser(USER, null);
    }

    private static Conversation conversation(String conversationId, String userId) {
        return new Conversation(conversationId, userId, "b1", "title", ConversationType.GROUP,
                List.of("b1", "b2"), Map.of(), NOW, NOW);
    }

    private static AgentTask task(String taskId, String botId) {
        return taskWithConversation(taskId, botId, CONVERSATION);
    }

    private static AgentTask taskWithConversation(String taskId, String botId,
            String conversationId) {
        return new AgentTask(taskId, null, USER, botId, null, conversationId, "goal",
                TaskStatus.RUNNING, TaskPriority.NORMAL, Map.of(), null, null, 0, 3, null, null,
                null, "deterministic", NOW, NOW, null, null);
    }

    private static PlatformEvent event(String eventId, long sequence, String taskId, String botId,
            Map<String, Object> payload) {
        return new PlatformEvent(eventId, sequence, USER, botId, taskId, "run", "agent", null,
                PlatformEventType.AGENT_TEXT, payload, NOW);
    }
}
