package com.example.grokbot.agent.runtime.springai;

import com.example.grokbot.common.util.Texts;
import java.util.List;
import java.util.UUID;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.chat.prompt.ChatOptions;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.chat.metadata.ChatResponseMetadata;
import org.springframework.ai.chat.metadata.DefaultUsage;
import reactor.core.publisher.Flux;

/**
 * Deterministic Spring AI {@link ChatModel} used when no OpenAI compatible key is configured.
 *
 * <p>It answers from the last user message with a stable Markdown document, so the Spring AI
 * {@code ChatClient} pipeline (system/user messages, advisors, streaming, content aggregation) is
 * exercised end to end without any network access.
 */
public final class DeterministicChatModel implements ChatModel {

    private final String modelName;
    private final int maxPromptChars;

    public DeterministicChatModel(String modelName) {
        this(modelName, 2000);
    }

    public DeterministicChatModel(String modelName, int maxPromptChars) {
        this.modelName = Texts.isBlank(modelName) ? "deterministic-spring-ai" : modelName;
        this.maxPromptChars = maxPromptChars <= 0 ? 2000 : maxPromptChars;
    }

    @Override
    public ChatResponse call(Prompt prompt) {
        String question = lastUserText(prompt);
        String answer = answer(question);
        AssistantMessage message = new AssistantMessage(answer);
        DefaultUsage usage = new DefaultUsage(Math.max(1, question.length() / 4),
                Math.max(1, answer.length() / 4));
        ChatResponseMetadata metadata = ChatResponseMetadata.builder()
                .id("det_" + UUID.randomUUID().toString().replace("-", ""))
                .model(modelName)
                .usage(usage)
                .build();
        return new ChatResponse(List.of(new Generation(message)), metadata);
    }

    @Override
    public Flux<ChatResponse> stream(Prompt prompt) {
        return Flux.defer(() -> Flux.just(call(prompt)));
    }

    @Override
    public ChatOptions getOptions() {
        return ChatOptions.builder().model(modelName).temperature(0.0d).build();
    }

    private String answer(String question) {
        // Keep only the Goal section; echoing Context/attachment/memory is both misleading and
        // pollutes the assistant reply that becomes the next turn's history.
        String goal = extractGoal(question);
        String trimmed = Texts.truncate(goal, Math.min(maxPromptChars, 600));
        return "# Result\n\n"
                + "Deterministic Spring AI run. No external model is configured; this is an "
                + "offline placeholder, not a real answer.\n\n"
                + "## Goal\n" + (trimmed.isBlank() ? "(empty)" : trimmed) + "\n\n"
                + "## Answer\n"
                + "Completed deterministically through the Spring AI ChatClient pipeline. "
                + "Configure GROKBOT_LLM_API_KEY and restart to generate real content.\n";
    }

    private static String extractGoal(String prompt) {
        if (Texts.isBlank(prompt)) {
            return "";
        }
        String marker = "Goal:";
        int start = prompt.indexOf(marker);
        if (start < 0) {
            return prompt.strip();
        }
        int from = start + marker.length();
        int context = prompt.indexOf("=== REFERENCE CONTEXT", from);
        if (context < 0) {
            context = prompt.indexOf("\nContext:", from);
        }
        int end = context >= 0 ? context : prompt.length();
        return prompt.substring(from, end).strip();
    }

    private static String lastUserText(Prompt prompt) {
        if (prompt == null || prompt.getInstructions() == null) {
            return "";
        }
        List<Message> messages = prompt.getInstructions();
        for (int i = messages.size() - 1; i >= 0; i--) {
            if (messages.get(i) instanceof UserMessage user) {
                String text = user.getText();
                if (!Texts.isBlank(text)) {
                    return text;
                }
            }
        }
        return "";
    }
}
