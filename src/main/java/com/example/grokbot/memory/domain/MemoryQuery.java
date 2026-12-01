package com.example.grokbot.memory.domain;

import com.example.grokbot.common.enums.MemoryLayer;
import com.example.grokbot.common.enums.MemoryType;
import java.util.Set;

/** Recall query. Retrieval is ranked and compressed before it reaches a prompt. */
public record MemoryQuery(
        String userId,
        String botId,
        String projectId,
        String conversationId,
        String text,
        Set<MemoryLayer> layers,
        Set<MemoryType> types,
        double minImportance,
        int limit,
        int charBudget) {

    /** Long term layers; L1 working memory is loaded separately through the working store. */
    public static final Set<MemoryLayer> DEFAULT_LAYERS =
            Set.of(MemoryLayer.EPISODIC, MemoryLayer.SEMANTIC, MemoryLayer.ARTIFACT);

    public MemoryQuery {
        layers = layers == null || layers.isEmpty() ? DEFAULT_LAYERS : Set.copyOf(layers);
        types = types == null ? Set.of() : Set.copyOf(types);
        limit = limit <= 0 ? 10 : Math.min(limit, 50);
        charBudget = charBudget <= 0 ? 4000 : charBudget;
    }

    public static MemoryQuery forText(String userId, String botId, String text) {
        return new MemoryQuery(userId, botId, null, null, text, null, null, 0.0, 10, 4000);
    }

    /**
     * Recall for one conversation: the repository keeps returning long term memories from every
     * conversation of the tenant/bot, while the working memory store is scoped to this conversation.
     */
    public static MemoryQuery forConversation(String userId, String botId, String conversationId,
            String text) {
        return new MemoryQuery(userId, botId, null, conversationId, text, null, null, 0.0, 10, 4000);
    }

    public static MemoryQuery forConversation(String userId, String botId, String conversationId,
            String text, int limit, int charBudget) {
        return new MemoryQuery(userId, botId, null, conversationId, text, null, null, 0.0, limit,
                charBudget);
    }

    /** True when the query is deliberately scoped to the current conversation's L1 layer. */
    public boolean workingOnly() {
        return layers != null && !layers.isEmpty()
                && layers.stream().allMatch(layer -> layer == MemoryLayer.WORKING);
    }
}
