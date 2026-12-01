package com.example.grokbot.chat;

import com.example.grokbot.chat.domain.ChatMessage;
import com.example.grokbot.chat.domain.ChatTurnResult;
import com.example.grokbot.chat.domain.Conversation;
import com.example.grokbot.chat.domain.ConversationType;
import com.example.grokbot.chat.domain.SendMessageCommand;
import java.util.List;
import reactor.core.publisher.Mono;

/** Chat application service: conversations, messages and task triggering. */
public interface ChatService {

    Mono<Conversation> createConversation(String userId, String botId, String title,
            ConversationType type, List<String> participantBotIds);

    Mono<Conversation> getConversation(String userId, String conversationId);

    Mono<List<Conversation>> listConversations(String userId, String botId, int limit, int offset);

    Mono<List<Conversation>> listAllConversations(String userId, int limit, int offset);

    Mono<ChatTurnResult> sendMessage(String userId, String conversationId, SendMessageCommand command);

    Mono<List<ChatMessage>> listMessages(String userId, String conversationId, int limit, int offset);

    Mono<ChatMessage> appendAssistantMessage(String userId, String botId, String conversationId,
            String taskId, String content);
}
