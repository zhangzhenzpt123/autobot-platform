package com.example.grokbot.interfaces.http;

import com.example.grokbot.artifact.domain.Artifact;
import com.example.grokbot.chat.ChatService;
import com.example.grokbot.chat.ConversationArchiveService;
import com.example.grokbot.chat.service.ConversationEventService;
import com.example.grokbot.chat.domain.ChatMessage;
import com.example.grokbot.chat.domain.ChatTurnResult;
import com.example.grokbot.chat.domain.Conversation;
import com.example.grokbot.chat.domain.ConversationType;
import com.example.grokbot.chat.domain.DeepSeekChatOptions;
import com.example.grokbot.chat.domain.SendMessageCommand;
import com.example.grokbot.common.security.TenantContext;
import com.example.grokbot.common.util.PageResult;
import com.example.grokbot.event.domain.PlatformEvent;
import com.example.grokbot.interfaces.http.dto.CreateChatRequest;
import com.example.grokbot.interfaces.http.dto.SendMessageRequest;
import com.example.grokbot.knowledge.KnowledgeBaseService;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import org.springframework.http.MediaType;
import org.springframework.http.codec.ServerSentEvent;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

/** Chat management API: conversations and messages. */
@RestController
@RequestMapping("/v1")
public class ChatController {

    private final ChatService chatService;
    private final ConversationArchiveService conversationArchive;
    private final ConversationEventService conversationEvents;
    private KnowledgeBaseService knowledgeBases;

    public ChatController(ChatService chatService,
            ConversationArchiveService conversationArchive,
            ConversationEventService conversationEvents) {
        this.chatService = chatService;
        this.conversationArchive = conversationArchive;
        this.conversationEvents = conversationEvents;
    }

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    public void setKnowledgeBaseService(KnowledgeBaseService knowledgeBases) {
        this.knowledgeBases = knowledgeBases;
    }

    @PostMapping("/bots/{botId}/chats")
    public Mono<Conversation> create(@PathVariable String botId, @RequestBody(required = false) CreateChatRequest request) {
        CreateChatRequest body = request == null ? new CreateChatRequest(null, null, List.of()) : request;
        ConversationType type = body.type() == null ? ConversationType.DIRECT
                : ConversationType.valueOf(body.type().toUpperCase());
        return TenantContext.userId().flatMap(userId -> chatService.createConversation(userId, botId,
                body.title(), type, body.participantBotIds()));
    }

    @GetMapping("/bots/{botId}/chats")
    public Mono<PageResult<Conversation>> listByBot(@PathVariable String botId,
            @RequestParam(defaultValue = "50") int limit, @RequestParam(defaultValue = "0") int offset) {
        return TenantContext.userId()
                .flatMap(userId -> chatService.listConversations(userId, botId, limit, offset)
                        .map(PageResult::of));
    }

    @GetMapping("/chats")
    public Mono<PageResult<Conversation>> listAll(
            @RequestParam(defaultValue = "50") int limit,
            @RequestParam(defaultValue = "0") int offset) {
        return TenantContext.userId().flatMap(userId -> chatService
                .listAllConversations(userId, limit, offset).map(PageResult::of));
    }

    @GetMapping("/chats/{conversationId}")
    public Mono<Conversation> get(@PathVariable String conversationId) {
        return TenantContext.userId().flatMap(userId -> chatService.getConversation(userId, conversationId));
    }

    @PostMapping("/chats/{conversationId}/messages")
    public Mono<ChatTurnResult> send(@PathVariable String conversationId,
            @RequestBody SendMessageRequest request) {
        return TenantContext.userId().flatMap(userId -> {
            String effort = com.example.grokbot.common.util.Texts
                    .isBlank(request.reasoningEffort()) ? null
                            : com.example.grokbot.common.enums.ReasoningEffort
                                    .parse(request.reasoningEffort()).id();
            List<String> attachmentIds = new ArrayList<>(request.attachmentIds());
            Mono<List<String>> knowledgeIds = knowledgeBases == null
                    || com.example.grokbot.common.util.Texts.isBlank(request.knowledgeBaseId())
                            ? Mono.just(List.of())
                            : knowledgeBases.attachmentIds(userId, request.knowledgeBaseId());
            return knowledgeIds.flatMap(ids -> {
                for (String id : ids) {
                    if (!attachmentIds.contains(id)) {
                        attachmentIds.add(id);
                    }
                }
                return chatService.sendMessage(userId, conversationId,
                        new SendMessageCommand(request.content(), request.metadata(),
                                attachmentIds,
                                new DeepSeekChatOptions(Boolean.TRUE.equals(request.webSearch()),
                                        Boolean.TRUE.equals(request.readUrl()),
                                        Boolean.TRUE.equals(request.safetyCheck())),
                                effort));
            });
        });
    }

    /**
     * Conversation-scoped SSE stream: every event of every task that belongs to the conversation,
     * including group-chat bots and brain-delegated child tasks. Supports Last-Event-ID replay.
     */
    @GetMapping(value = "/chats/{conversationId}/events", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public Flux<ServerSentEvent<PlatformEvent>> conversationEvents(
            @PathVariable String conversationId,
            @RequestHeader(name = "Last-Event-ID", required = false) String lastEventIdHeader,
            @RequestParam(name = "lastEventId", required = false) String lastEventIdParam) {
        String cursor = lastEventIdParam != null ? lastEventIdParam : lastEventIdHeader;
        return TenantContext.userId()
                .flatMapMany(userId -> conversationEvents.validate(userId, conversationId)
                        .thenMany(Flux.merge(conversationHeartbeats(),
                                conversationEvents.streamValidated(userId, conversationId, cursor)
                                        .map(this::toServerSentEvent))));
    }

    private ServerSentEvent<PlatformEvent> toServerSentEvent(PlatformEvent event) {
        return ServerSentEvent.<PlatformEvent>builder()
                .id(String.valueOf(event.sequence()))
                .event(event.eventType().name())
                .data(event)
                .build();
    }

    /** Comment-only frames flush headers immediately and keep idle SSE connections alive. */
    private static Flux<ServerSentEvent<PlatformEvent>> conversationHeartbeats() {
        return Flux.interval(Duration.ZERO, Duration.ofSeconds(15))
                .map(tick -> ServerSentEvent.<PlatformEvent>builder()
                        .comment("keep-alive")
                        .build());
    }

    @GetMapping("/chats/{conversationId}/artifacts")
    public Mono<PageResult<Artifact>> conversationArtifacts(@PathVariable String conversationId) {
        return TenantContext.userId().flatMap(userId ->
                conversationArchive.artifacts(userId, conversationId).map(PageResult::of));
    }

    @GetMapping("/chats/{conversationId}/artifacts/archive")
    public Mono<org.springframework.http.ResponseEntity<byte[]>> conversationArchive(
            @PathVariable String conversationId) {
        return TenantContext.userId()
                .flatMap(userId -> conversationArchive.archive(userId, conversationId)
                        .map(archive -> org.springframework.http.ResponseEntity.ok()
                                .contentType(org.springframework.http.MediaType
                                        .parseMediaType("application/zip"))
                                .header("Content-Disposition",
                                        "attachment; filename=\"" + archive.fileName() + "\"")
                                .header("X-Artifact-Count",
                                        String.valueOf(archive.artifactCount()))
                                .body(archive.content())));
    }

    @GetMapping("/chats/{conversationId}/messages")
    public Mono<PageResult<ChatMessage>> messages(@PathVariable String conversationId,
            @RequestParam(defaultValue = "100") int limit, @RequestParam(defaultValue = "0") int offset) {
        return TenantContext.userId()
                .flatMap(userId -> chatService.listMessages(userId, conversationId, limit, offset)
                        .map(PageResult::of));
    }
}