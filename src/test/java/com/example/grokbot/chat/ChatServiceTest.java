package com.example.grokbot.chat;

import static org.assertj.core.api.Assertions.assertThat;

import com.example.grokbot.agent.domain.AgentTask;
import com.example.grokbot.chat.domain.ChatMessage;
import com.example.grokbot.chat.domain.ChatTurnResult;
import com.example.grokbot.chat.domain.ConversationType;
import com.example.grokbot.chat.domain.SendMessageCommand;
import com.example.grokbot.chat.repository.ChatMessageRepositoryAdapter;
import com.example.grokbot.chat.repository.ConversationRepositoryAdapter;
import com.example.grokbot.chat.service.ChatServiceImpl;
import com.example.grokbot.common.enums.MessageRole;
import com.example.grokbot.common.enums.TaskPriority;
import com.example.grokbot.common.enums.TaskStatus;
import com.example.grokbot.infrastructure.persistence.InMemoryDocumentStore;
import com.example.grokbot.task.TaskService;
import com.example.grokbot.task.domain.SubmitTaskCommand;
import com.example.grokbot.task.domain.TaskQuery;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;

class ChatServiceTest {

    private final List<SubmitTaskCommand> submitted = new ArrayList<>();
    private ChatService chatService;

    /** Minimal fake task service; the real implementation is owned by the task-runtime module. */
    private final TaskService taskService = new TaskService() {
        private final AtomicInteger counter = new AtomicInteger();

        @Override
        public Mono<AgentTask> submit(SubmitTaskCommand command) {
            submitted.add(command);
            int id = counter.incrementAndGet();
            return Mono.just(new AgentTask("task-" + id, command.parentTaskId(), command.userId(),
                    command.botId(), null, command.conversationId(), command.goal(), TaskStatus.QUEUED,
                    command.priority(), command.context(), null, null, 0, 3, null, null,
                    command.idempotencyKey(), null, Instant.now(), Instant.now(), null, null));
        }

        @Override
        public Mono<AgentTask> get(String taskId) {
            return Mono.empty();
        }

        @Override
        public Mono<AgentTask> get(String userId, String taskId) {
            return Mono.empty();
        }

        @Override
        public Mono<List<AgentTask>> list(TaskQuery query) {
            return Mono.just(List.of());
        }

        @Override
        public Mono<AgentTask> cancel(String taskId) {
            return Mono.empty();
        }

        @Override
        public Mono<AgentTask> pause(String taskId) {
            return Mono.empty();
        }

        @Override
        public Mono<AgentTask> resume(String taskId) {
            return Mono.empty();
        }

        @Override
        public Mono<AgentTask> retry(String taskId) {
            return Mono.empty();
        }

        @Override
        public Mono<List<AgentTask>> children(String taskId) {
            return Mono.just(List.of());
        }

        @Override
        public Mono<Integer> activeChildren(String parentTaskId) {
            return Mono.just(0);
        }

        @Override
        public Mono<Void> onChildCompleted(String parentTaskId) {
            return Mono.empty();
        }

        @Override
        public Mono<Long> count(String userId, TaskStatus status) {
            return Mono.just(0L);
        }
    };

    @BeforeEach
    void setUp() {
        InMemoryDocumentStore store = new InMemoryDocumentStore();
        chatService = new ChatServiceImpl(new ConversationRepositoryAdapter(store),
                new ChatMessageRepositoryAdapter(store), taskService, Clock.systemUTC());
    }

    @Test
    void persistsUserMessageAndDispatchesOneTaskPerBot() {
        StepVerifier.create(chatService.createConversation("u1", "bot-a", "Group", ConversationType.GROUP,
                                List.of("bot-a", "bot-b"))
                        .flatMap(conversation -> chatService.sendMessage("u1", conversation.conversationId(),
                                new SendMessageCommand("Research competitors", Map.of()))))
                .assertNext(result -> {
                    assertThat(result.userMessage().role()).isEqualTo(MessageRole.USER);
                    assertThat(result.taskIds()).hasSize(2);
                    assertThat(submitted).hasSize(2);
                    assertThat(submitted).allSatisfy(command ->
                            assertThat(command.context()).containsKey("conversationId"));
                })
                .verifyComplete();
    }

    @Test
    @SuppressWarnings("unchecked")
    void earlierAttachmentIdsStayAvailableOnFollowUpTurns() {
        StepVerifier.create(chatService.createConversation("u1", "bot-a", null, ConversationType.DIRECT,
                                List.of())
                        .flatMap(conversation -> chatService
                                .sendMessage("u1", conversation.conversationId(),
                                        new SendMessageCommand("first turn", Map.of(),
                                                List.of("att-1")))
                                .then(chatService.sendMessage("u1", conversation.conversationId(),
                                        new SendMessageCommand("second turn", Map.of())))
                                .thenReturn(submitted)))
                .assertNext(commands -> {
                    assertThat(commands).hasSize(2);
                    List<String> first = (List<String>) commands.get(0).context()
                            .get("conversationAttachmentIds");
                    assertThat(first).contains("att-1");
                    List<String> second = (List<String>) commands.get(1).context()
                            .get("conversationAttachmentIds");
                    assertThat(second).contains("att-1");
                    // The pre-rendered dead field is gone; the assembler rebuilds from messages.
                    assertThat(commands.get(1).context()).doesNotContainKey("conversationContext");
                })
                .verifyComplete();
    }

    @Test
    void assistantReplyIsIdempotentPerTask() {
        StepVerifier.create(chatService.createConversation("u1", "bot-a", null, ConversationType.DIRECT, List.of())
                        .flatMap(conversation -> chatService.appendAssistantMessage("u1", "bot-a",
                                        conversation.conversationId(), "task-9", "Answer")
                                .flatMap(first -> chatService.appendAssistantMessage("u1", "bot-a",
                                        conversation.conversationId(), "task-9", "Answer"))
                                .then(chatService.listMessages("u1", conversation.conversationId(), 10, 0))))
                .assertNext(messages -> {
                    assertThat(messages).hasSize(1);
                    assertThat(messages.get(0).content()).isEqualTo("Answer");
                })
                .verifyComplete();
    }

    @Test
    void rejectsEmptyMessages() {
        StepVerifier.create(chatService.createConversation("u1", "bot-a", null, ConversationType.DIRECT, List.of())
                        .flatMap(conversation -> chatService.sendMessage("u1", conversation.conversationId(),
                                new SendMessageCommand("  ", Map.of()))))
                .expectError()
                .verify();
    }
}
