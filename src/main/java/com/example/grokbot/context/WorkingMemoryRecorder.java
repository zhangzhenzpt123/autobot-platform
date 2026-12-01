package com.example.grokbot.context;

import com.example.grokbot.common.enums.MemoryLayer;
import com.example.grokbot.common.enums.MemoryType;
import com.example.grokbot.common.util.Texts;
import com.example.grokbot.memory.MemoryWriteService;
import com.example.grokbot.memory.domain.MemoryWriteCommand;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Mono;

/**
 * Writes the short lived L1 layer. Chat turns are recorded per (conversation, bot) so the next run
 * in the same conversation can recall what just happened even when the message window moved on.
 * Writes are best effort and never fail the chat request.
 */
@Component
public class WorkingMemoryRecorder {

    private static final Logger log = LoggerFactory.getLogger(WorkingMemoryRecorder.class);

    private final ObjectProvider<MemoryWriteService> memoryService;

    public WorkingMemoryRecorder(ObjectProvider<MemoryWriteService> memoryService) {
        this.memoryService = memoryService;
    }

    public Mono<Void> recordUserMessage(String userId, String botId, String conversationId,
            String messageId, String content) {
        return record(userId, botId, conversationId, null, messageId,
                "用户说：" + Texts.truncate(content == null ? "" : content.strip(), 1400),
                MemoryType.EPISODE, 0.35, "chat-user-turn");
    }

    public Mono<Void> recordAssistantMessage(String userId, String botId, String conversationId,
            String messageId, String content) {
        return record(userId, botId, conversationId, null, messageId,
                "助手回复：" + Texts.truncate(content == null ? "" : content.strip(), 1400),
                MemoryType.EPISODE, 0.3, "chat-assistant-turn");
    }

    public Mono<Void> recordTaskOutcome(String userId, String botId, String conversationId,
            String taskId, String goal, String outcome) {
        String content = "任务目标：" + Texts.truncate(goal == null ? "" : goal.strip(), 600)
                + "\n任务结果：" + Texts.truncate(outcome == null ? "" : outcome.strip(), 1200);
        return record(userId, botId, conversationId, taskId, null, content, MemoryType.EPISODE, 0.45,
                "task-outcome");
    }

    private Mono<Void> record(String userId, String botId, String conversationId, String taskId,
            String messageId, String content, MemoryType type, double importance, String source) {
        MemoryWriteService service = memoryService.getIfAvailable();
        if (service == null || Texts.isBlank(userId) || Texts.isBlank(conversationId)
                || Texts.isBlank(content)) {
            return Mono.empty();
        }
        Map<String, Object> metadata = new LinkedHashMap<>();
        metadata.put("source", source);
        metadata.put("confidence", 0.8);
        metadata.put("pinned", false);
        if (messageId != null) {
            metadata.put("messageId", messageId);
        }
        metadata.put("recordedAt", Instant.now().toString());
        MemoryWriteCommand command = new MemoryWriteCommand(userId, botId, null, conversationId,
                taskId, type, MemoryLayer.WORKING, content, null, List.of("working-memory", source),
                metadata, importance, source);
        return service.remember(command)
                .onErrorResume(error -> {
                    log.debug("Working memory write failed for {}: {}", conversationId,
                            error.toString());
                    return Mono.empty();
                });
    }
}
