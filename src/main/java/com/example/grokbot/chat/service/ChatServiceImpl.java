package com.example.grokbot.chat.service;

import com.example.grokbot.artifact.domain.Artifact;
import com.example.grokbot.artifact.ArtifactService;
import com.example.grokbot.attachment.AttachmentService;
import com.example.grokbot.chat.ChatService;
import com.example.grokbot.chat.domain.ChatMessage;
import com.example.grokbot.chat.domain.ChatTurnResult;
import com.example.grokbot.chat.domain.Conversation;
import com.example.grokbot.chat.domain.ConversationType;
import com.example.grokbot.chat.domain.DeepSeekChatOptions;
import com.example.grokbot.chat.domain.SendMessageCommand;
import com.example.grokbot.chat.repository.ChatMessageRepository;
import com.example.grokbot.chat.repository.ConversationRepository;
import com.example.grokbot.common.enums.MemoryLayer;
import com.example.grokbot.common.enums.MemoryType;
import com.example.grokbot.common.enums.MessageRole;
import com.example.grokbot.common.error.InvalidRequestException;
import com.example.grokbot.common.error.NotFoundException;
import com.example.grokbot.common.util.Ids;
import com.example.grokbot.common.util.Texts;
import com.example.grokbot.context.ConversationSummaryService;
import com.example.grokbot.context.WorkingMemoryRecorder;
import com.example.grokbot.deepseek.DeepSeekResearchService;
import com.example.grokbot.memory.domain.MemoryWriteCommand;
import com.example.grokbot.task.TaskService;
import com.example.grokbot.task.domain.SubmitTaskCommand;
import com.example.grokbot.task.domain.TaskQuery;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;

/** Default chat service: persists the turn, then fans out one durable task per addressed bot. */
@Service
public class ChatServiceImpl implements ChatService {

    private static final Logger log = LoggerFactory.getLogger(ChatServiceImpl.class);
    /** How many messages are scanned to discover attachments referenced earlier in the thread. */
    private static final int CONTEXT_MESSAGES = 60;
    /** How many earlier deliverables are handed to the context assembler as references. */
    private static final int MAX_PREVIOUS_ARTIFACTS = 5;

    private final ConversationRepository conversations;
    private final ChatMessageRepository messages;
    private final TaskService taskService;
    private final ObjectProvider<ArtifactService> artifactServices;
    private final Clock clock;
    private AttachmentService attachmentService;
    private DeepSeekResearchService researchService;
    private ObjectProvider<ConversationSummaryService> conversationSummaryServices;
    private ObjectProvider<WorkingMemoryRecorder> workingMemoryRecorder;

    /** Test-friendly constructor without artifact context support. */
    public ChatServiceImpl(ConversationRepository conversations, ChatMessageRepository messages,
            TaskService taskService, Clock clock) {
        this(conversations, messages, taskService, null, clock);
    }

    @Autowired
    public ChatServiceImpl(ConversationRepository conversations, ChatMessageRepository messages,
            TaskService taskService, ObjectProvider<ArtifactService> artifactServices, Clock clock) {
        this.conversations = conversations;
        this.messages = messages;
        this.taskService = taskService;
        this.artifactServices = artifactServices;
        this.clock = clock;
    }

    /** Optional so the chat service remains usable in tests without the attachment module. */
    @Autowired(required = false)
    public void setAttachmentService(AttachmentService attachmentService) {
        this.attachmentService = attachmentService;
    }

    /** Optional so unit tests do not need the DeepSeek application API client. */
    @Autowired(required = false)
    public void setResearchService(DeepSeekResearchService researchService) {
        this.researchService = researchService;
    }

    /** Optional rolling summary service (chat module stays usable without the context module). */
    @Autowired(required = false)
    public void setConversationSummaryServices(
            ObjectProvider<ConversationSummaryService> conversationSummaryServices) {
        this.conversationSummaryServices = conversationSummaryServices;
    }

    /** Optional L1 recorder. */
    @Autowired(required = false)
    public void setWorkingMemoryRecorder(ObjectProvider<WorkingMemoryRecorder> workingMemoryRecorder) {
        this.workingMemoryRecorder = workingMemoryRecorder;
    }

    @Override
    public Mono<Conversation> createConversation(String userId, String botId, String title,
            ConversationType type, List<String> participantBotIds) {
        Instant now = Instant.now(clock);
        List<String> participants = new ArrayList<>();
        if (botId != null && !botId.isBlank()) {
            participants.add(botId);
        }
        if (participantBotIds != null) {
            participantBotIds.stream().filter(id -> !participants.contains(id)).forEach(participants::add);
        }
        Conversation conversation = new Conversation(Ids.newId("conv"), userId, botId,
                Texts.isBlank(title) ? "New chat" : title,
                type == null ? ConversationType.DIRECT : type,
                participants, Map.of(), now, now);
        return conversations.save(conversation);
    }

    @Override
    public Mono<Conversation> getConversation(String userId, String conversationId) {
        return conversations.findById(userId, conversationId)
                .switchIfEmpty(Mono.error(new NotFoundException("conversation", conversationId)));
    }

    @Override
    public Mono<List<Conversation>> listConversations(String userId, String botId, int limit, int offset) {
        if (botId == null || botId.isBlank()) {
            return conversations.findByUser(userId, limit, offset).collectList();
        }
        return conversations.findByBot(userId, botId, limit, offset).collectList();
    }

    @Override
    public Mono<List<Conversation>> listAllConversations(String userId, int limit, int offset) {
        return conversations.findByUser(userId, limit, offset).collectList();
    }

    @Override
    public Mono<ChatTurnResult> sendMessage(String userId, String conversationId, SendMessageCommand command) {
        if (command == null || Texts.isBlank(command.content())) {
            return Mono.error(new InvalidRequestException("Message content is required"));
        }
        return getConversation(userId, conversationId)
                .flatMap(conversation -> enrichment(command)
                        .flatMap(enrichment -> {
                            Instant now = Instant.now(clock);
                            List<String> allAttachmentIds = mergeAttachmentIds(conversation,
                                    command.attachmentIds());
                            Map<String, Object> messageMetadata = new LinkedHashMap<>(command.metadata());
                            if (!command.attachmentIds().isEmpty()) {
                                messageMetadata.put("attachmentIds", command.attachmentIds());
                            }
                            if (!Texts.isBlank(command.reasoningEffort())) {
                                messageMetadata.put("reasoningEffort",
                                        command.reasoningEffort());
                            }
                            if (!enrichment.sources().isEmpty()) {
                                List<Map<String, Object>> sources = new ArrayList<>();
                                for (DeepSeekResearchService.Source source : enrichment.sources()) {
                                    Map<String, Object> view = new LinkedHashMap<>();
                                    view.put("title", source.title());
                                    view.put("url", source.url());
                                    view.put("snippet", source.snippet());
                                    sources.add(view);
                                }
                                messageMetadata.put("deepseekSources", sources);
                            }
                            messageMetadata.put("deepseekSafetyChecked", enrichment.safetyChecked());
                            ChatMessage userMessage = new ChatMessage(Ids.newId("msg"), conversationId,
                                    userId, conversation.botId(), null, MessageRole.USER,
                                    command.content().trim(), messageMetadata, now);
                            return messages.append(userMessage)
                                    .flatMap(saved -> attachmentsFor(userId, command.attachmentIds()))
                                    .flatMap(attachmentContext -> contextSnapshot(conversationId)
                                            .flatMap(contextMessages -> {
                                                Conversation updated = withConversationState(
                                                        conversation, contextMessages, allAttachmentIds,
                                                        now);
                                                return conversations.save(updated)
                                                        .then(dispatchToBots(updated, userMessage,
                                                                contextMessages, attachmentContext,
                                                                enrichment, now));
                                            }));
                        }));
    }

    private Mono<DeepSeekResearchService.Enrichment> enrichment(SendMessageCommand command) {
        DeepSeekChatOptions options = command.deepseek();
        boolean requested = options != null && options.any();
        boolean auto = !requested && DeepSeekResearchService.looksLikeResearch(command.content());
        if (researchService == null || (!requested && !auto)) {
            return Mono.just(DeepSeekResearchService.Enrichment.plain(command.content()));
        }
        DeepSeekChatOptions effective = requested ? options
                : new DeepSeekChatOptions(true, false, false);
        Mono<DeepSeekResearchService.Enrichment> research =
                researchService.enrich(command.content(), effective);
        if (requested) {
            return research;
        }
        // Auto web search is best-effort: a network/API failure must not block an ordinary chat.
        return research.onErrorResume(error -> {
            log.warn("Auto DeepSeek research failed, falling back to plain prompt: {}",
                    error.getMessage());
            return Mono.just(DeepSeekResearchService.Enrichment.plain(command.content()));
        });
    }

    private Mono<AttachmentService.AttachmentContext> attachmentsFor(String userId,
            List<String> attachmentIds) {
        if (attachmentService == null || attachmentIds == null || attachmentIds.isEmpty()) {
            return Mono.just(new AttachmentService.AttachmentContext("", List.of(), List.of(),
                    List.of()));
        }
        return attachmentService.contextFor(userId, attachmentIds);
    }

    private Mono<List<ChatMessage>> contextSnapshot(String conversationId) {
        return messages.findRecent(conversationId, CONTEXT_MESSAGES).collectList();
    }

    private Conversation withConversationState(Conversation source, List<ChatMessage> history,
            List<String> attachmentIds, Instant now) {
        Map<String, Object> metadata = new LinkedHashMap<>(source.metadata());
        if (!attachmentIds.isEmpty()) {
            metadata.put("attachmentIds", attachmentIds);
        }
        return new Conversation(source.conversationId(), source.userId(), source.botId(),
                source.title(), source.type(), source.participantBotIds(), metadata,
                source.createdAt(), now);
    }

    private List<String> mergeAttachmentIds(Conversation conversation, List<String> current) {
        LinkedHashSet<String> ids = new LinkedHashSet<>();
        Object previous = conversation.metadata().get("attachmentIds");
        if (previous instanceof List<?> values) {
            for (Object value : values) {
                if (value != null && !String.valueOf(value).isBlank()) {
                    ids.add(String.valueOf(value));
                }
            }
        }
        if (current != null) {
            for (String value : current) {
                if (value != null && !value.isBlank()) {
                    ids.add(value);
                }
            }
        }
        return List.copyOf(ids);
    }

    private Mono<ChatTurnResult> dispatchToBots(Conversation conversation, ChatMessage userMessage,
            List<ChatMessage> contextMessages, AttachmentService.AttachmentContext attachmentContext,
            DeepSeekResearchService.Enrichment enrichment, Instant now) {
        List<String> targets = resolveTargets(conversation);
        if (targets.isEmpty()) {
            return Mono.error(new InvalidRequestException("Conversation has no bot participant"));
        }
        // Attachments of every recent turn are referenced, not just the ones of this message, so a
        // follow-up turn can still use a document uploaded three turns ago.
        List<String> conversationAttachmentIds = new ArrayList<>(attachmentIdsIn(contextMessages));
        Object persistedAttachmentIds = conversation.metadata().get("attachmentIds");
        if (persistedAttachmentIds instanceof List<?> persisted) {
            for (Object id : persisted) {
                if (id != null && !String.valueOf(id).isBlank()
                        && !conversationAttachmentIds.contains(String.valueOf(id))) {
                    conversationAttachmentIds.add(String.valueOf(id));
                }
            }
        }
        if (attachmentContext != null) {
            for (String id : attachmentContext.attachmentIds()) {
                if (!conversationAttachmentIds.contains(id)) {
                    conversationAttachmentIds = new ArrayList<>(conversationAttachmentIds);
                    conversationAttachmentIds.add(id);
                }
            }
        }
        List<String> finalConversationAttachmentIds = List.copyOf(conversationAttachmentIds);
        List<String> taskIds = new ArrayList<>();
        Mono<Void> chain = Mono.empty();
        for (String botId : targets) {
            chain = chain.then(Mono.defer(() -> previousArtifacts(conversation, botId)
                    .flatMap(previous -> {
                        Map<String, Object> taskContext = new LinkedHashMap<>();
                        taskContext.put("conversationId", conversation.conversationId());
                        taskContext.put("botId", botId);
                        taskContext.put("messageId", userMessage.messageId());
                        taskContext.put("contextVersion", 2);
                        taskContext.put("origin", "chat");
                        taskContext.put("originalPrompt", userMessage.content());
                        if (!finalConversationAttachmentIds.isEmpty()) {
                            taskContext.put("conversationAttachmentIds", finalConversationAttachmentIds);
                        }
                        if (!enrichment.sources().isEmpty()) {
                            taskContext.put("deepseekSources", enrichment.sources().stream()
                                    .map(source -> Map.of("title", source.title(),
                                            "url", source.url(), "snippet", source.snippet()))
                                    .toList());
                        }
                        taskContext.put("deepseekSafetyChecked", enrichment.safetyChecked());
                        Object requestedEffort = userMessage.metadata().get("reasoningEffort");
                        if (requestedEffort != null
                                && !String.valueOf(requestedEffort).isBlank()) {
                            taskContext.put("reasoningEffort", requestedEffort);
                        }
                        copyPresentationOptions(userMessage.metadata(), taskContext);
                        if (attachmentContext != null && !attachmentContext.attachmentIds().isEmpty()) {
                            taskContext.put("attachmentIds", attachmentContext.attachmentIds());
                            taskContext.put("attachmentNames", attachmentContext.names());
                            taskContext.put("imageAttachments", attachmentContext.imageNames());
                        }
                        // Keep the goal to the user's actual request. Attachment bodies are
                        // injected by AgentContextAssembler as a clearly labelled reference block;
                        // pasting them into the goal made models treat document content as
                        // instructions and polluted the next turn's history with huge echoes.
                        String goal = enrichment.prompt();
                        if (!previous.isEmpty()) {
                            Artifact base = previous.get(0);
                            taskContext.put("previousArtifactId", base.artifactId());
                            taskContext.put("previousArtifactName", base.name());
                            taskContext.put("previousArtifactMimeType", base.mimeType());
                            taskContext.put("previousArtifactIds", previous.stream()
                                    .map(Artifact::artifactId).toList());
                            goal = goal + renderPreviousArtifactHint(previous);
                        }
                        SubmitTaskCommand submit = new SubmitTaskCommand(conversation.userId(), botId,
                                conversation.conversationId(), null, goal,
                                com.example.grokbot.common.enums.TaskPriority.NORMAL, null,
                                "chat:" + userMessage.messageId() + ":" + botId, taskContext);
                        return taskService.submit(submit)
                                .doOnNext(task -> taskIds.add(task.taskId()))
                                .then();
                    })));
        }
        return chain.then(Mono.defer(() -> {
            Conversation updated = new Conversation(conversation.conversationId(), conversation.userId(),
                    conversation.botId(), conversation.title(), conversation.type(),
                    conversation.participantBotIds(), conversation.metadata(), conversation.createdAt(), now);
            recordWorkingMemory(conversation, userMessage, targets);
            refreshConversationSummaries(conversation, targets);
            return conversations.save(updated).thenReturn(
                    new ChatTurnResult(userMessage, List.copyOf(taskIds), List.copyOf(targets)));
        }));
    }

    /**
     * Finds the earlier deliverables of this conversation and hands their ids to the task context.
     * Content is loaded and budgeted at execution time by the context assembler (head + outline +
     * tail), so this method stays cheap and the task document never carries a 12k character body.
     */
    private Mono<List<Artifact>> previousArtifacts(Conversation conversation, String botId) {
        ArtifactService artifacts = artifactServices == null ? null : artifactServices.getIfAvailable();
        if (artifacts == null) {
            return Mono.just(List.of());
        }
        return taskService.list(new TaskQuery(conversation.userId(), botId, null, null, 100, 0))
                .flatMapIterable(tasks -> tasks)
                .filter(task -> conversation.conversationId()
                        .equals(task.context().get("conversationId")))
                .take(MAX_PREVIOUS_ARTIFACTS + 2)
                .concatMap(task -> artifacts.findByTask(conversation.userId(), task.taskId())
                        .next()
                        .onErrorResume(error -> Mono.empty()))
                .take(MAX_PREVIOUS_ARTIFACTS)
                .collectList();
    }

    private String renderPreviousArtifactHint(List<Artifact> previous) {
        StringBuilder builder = new StringBuilder();
        builder.append("\n\n## 连续对话：上一版交付物\n")
                .append("请保留未要求变更的部分，并在需要时改写完整交付物（不要只输出差异）。\n");
        for (int i = 0; i < previous.size(); i++) {
            Artifact artifact = previous.get(i);
            builder.append("- ").append(i == 0 ? "上一版交付物" : "本会话其他交付物")
                    .append("：").append(artifact.name())
                    .append("（").append(artifact.mimeType())
                    .append("，artifactId=").append(artifact.artifactId())
                    .append("，version=").append(artifact.version()).append("）\n");
        }
        builder.append("完整内容、结构摘要与头尾摘录会随上下文注入；如需全文请按 artifactId 读取。\n");
        return builder.toString();
    }

    /** Attachment ids referenced by any message in the recent window (older turns included). */
    private static List<String> attachmentIdsIn(List<ChatMessage> history) {
        LinkedHashSet<String> ids = new LinkedHashSet<>();
        if (history == null) {
            return List.of();
        }
        for (ChatMessage message : history) {
            Object raw = message.metadata().get("attachmentIds");
            if (raw instanceof List<?> list) {
                for (Object entry : list) {
                    if (entry != null && !String.valueOf(entry).isBlank()) {
                        ids.add(String.valueOf(entry));
                    }
                }
            }
        }
        return List.copyOf(ids);
    }

    private void recordWorkingMemory(Conversation conversation, ChatMessage userMessage,
            List<String> targets) {
        WorkingMemoryRecorder recorder = workingMemoryRecorder == null ? null
                : workingMemoryRecorder.getIfAvailable();
        if (recorder == null) {
            return;
        }
        for (String botId : targets) {
            recorder.recordUserMessage(conversation.userId(), botId, conversation.conversationId(),
                            userMessage.messageId(), userMessage.content())
                    .subscribeOn(Schedulers.boundedElastic())
                    .subscribe(ignored -> {
                    }, error -> log.debug("L1 working memory write failed: {}", error.toString()));
        }
    }

    private void refreshConversationSummaries(Conversation conversation, List<String> targets) {
        ConversationSummaryService summaries = conversationSummaryServices == null ? null
                : conversationSummaryServices.getIfAvailable();
        if (summaries == null) {
            return;
        }
        for (String botId : targets) {
            summaries.refreshAsync(conversation.userId(), botId, conversation.conversationId());
        }
    }

    /** Presentation options are small, non-secret metadata; forward them to the deliverable renderer. */
    private static void copyPresentationOptions(Map<String, Object> messageMetadata,
            Map<String, Object> taskContext) {
        if (messageMetadata == null || messageMetadata.isEmpty()) {
            return;
        }
        for (String key : List.of("pptTemplate", "pptTheme", "pptAccent", "pptIcons",
                "pptIllustrations", "pptAssets")) {
            Object value = messageMetadata.get(key);
            if (value != null) {
                taskContext.put(key, value);
            }
        }
        Object nested = messageMetadata.get("ppt");
        if (nested instanceof Map<?, ?> map) {
            taskContext.put("ppt", map);
        }
    }

    private List<String> resolveTargets(Conversation conversation) {
        if (conversation.type() == ConversationType.GROUP && !conversation.participantBotIds().isEmpty()) {
            return conversation.participantBotIds();
        }
        if (conversation.botId() == null || conversation.botId().isBlank()) {
            return conversation.participantBotIds();
        }
        return List.of(conversation.botId());
    }

    @Override
    public Mono<List<ChatMessage>> listMessages(String userId, String conversationId, int limit, int offset) {
        return getConversation(userId, conversationId)
                .flatMap(conversation -> messages.findPage(conversationId, limit, offset).collectList());
    }

    @Override
    public Mono<ChatMessage> appendAssistantMessage(String userId, String botId, String conversationId,
            String taskId, String content) {
        return messages.existsAssistantForTask(taskId)
                .flatMap(exists -> {
                    if (Boolean.TRUE.equals(exists)) {
                        return Mono.empty();
                    }
                    ChatMessage message = new ChatMessage(Ids.newId("msg"), conversationId, userId,
                            botId, taskId, MessageRole.ASSISTANT, content, Map.of(),
                            Instant.now(clock));
                    return messages.append(message);
                });
    }
}