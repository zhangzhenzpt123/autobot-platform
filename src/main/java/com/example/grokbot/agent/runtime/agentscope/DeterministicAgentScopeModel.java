package com.example.grokbot.agent.runtime.agentscope;

import com.example.grokbot.common.util.Texts;
import io.agentscope.core.message.Msg;
import io.agentscope.core.message.TextBlock;
import io.agentscope.core.model.ChatResponse;
import io.agentscope.core.model.ChatUsage;
import io.agentscope.core.model.GenerateOptions;
import io.agentscope.core.model.Model;
import io.agentscope.core.model.ToolSchema;
import java.util.List;
import java.util.UUID;
import reactor.core.publisher.Flux;

/**
 * Deterministic {@link Model} for AgentScope driven runs.
 *
 * <p>The real {@code ReActAgent} loop is used unchanged; only the model is replaced. It never emits
 * tool calls, so the loop terminates after exactly one reasoning iteration and the whole platform
 * can be exercised offline (tests, e2e, CI) with reproducible output.
 */
public final class DeterministicAgentScopeModel implements Model {

    private final String modelName;
    private final int maxPromptChars;

    public DeterministicAgentScopeModel(String modelName) {
        this(modelName, 2000);
    }

    public DeterministicAgentScopeModel(String modelName, int maxPromptChars) {
        this.modelName = Texts.isBlank(modelName) ? "deterministic-agentscope" : modelName;
        this.maxPromptChars = maxPromptChars <= 0 ? 2000 : maxPromptChars;
    }

    @Override
    public Flux<ChatResponse> stream(List<Msg> messages, List<ToolSchema> tools,
            GenerateOptions options) {
        return Flux.defer(() -> {
            String question = lastUserText(messages);
            String answer = answer(question, tools);
            ChatResponse response = ChatResponse.builder()
                    .id("det_" + UUID.randomUUID().toString().replace("-", ""))
                    .content(List.of(TextBlock.builder().text(answer).build()))
                    .usage(ChatUsage.builder()
                            .inputTokens(Math.max(1, question.length() / 4))
                            .outputTokens(Math.max(1, answer.length() / 4))
                            .time(0.001)
                            .build())
                    .finishReason("stop")
                    .build();
            return Flux.just(response);
        });
    }

    @Override
    public String getModelName() {
        return modelName;
    }

    private String answer(String question, List<ToolSchema> tools) {
        // Only keep the user's actual goal. Echoing the full prompt (including Context/attachment/
        // memory blocks) would create a huge assistant reply that then pollutes the next turn.
        String goal = extractGoal(question);
        String trimmed = Texts.truncate(goal, Math.min(maxPromptChars, 600));
        StringBuilder answer = new StringBuilder();
        answer.append("# Result\n\n");
        answer.append("Deterministic AgentScope run. No external model is configured; this is an ")
                .append("offline placeholder, not a real answer.\n\n");
        answer.append("## Goal\n").append(trimmed.isBlank() ? "(empty)" : trimmed).append("\n\n");
        answer.append("## Answer\n");
        answer.append("Completed deterministically inside the standard ReAct loop. ");
        if (tools == null || tools.isEmpty()) {
            answer.append("No tools were exposed to the model.");
        } else {
            answer.append(tools.size()).append(" tool(s) were available, none were needed.");
        }
        answer.append(" Configure GROKBOT_LLM_API_KEY and restart to generate real content.\n");
        return answer.toString();
    }

    /** Extracts only the Goal section from AgentRuntimeSupport.userPrompt. */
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

    private static String lastUserText(List<Msg> messages) {
        if (messages == null || messages.isEmpty()) {
            return "";
        }
        for (int i = messages.size() - 1; i >= 0; i--) {
            Msg message = messages.get(i);
            String role = message.getRole() == null ? "" : message.getRole().name();
            if (role.toLowerCase(java.util.Locale.ROOT).contains("user")) {
                return message.getTextContent();
            }
        }
        return messages.get(messages.size() - 1).getTextContent();
    }
}
