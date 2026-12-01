package com.example.grokbot.context;

import com.example.grokbot.common.persistence.Collections;
import com.example.grokbot.infrastructure.persistence.DocumentStore;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Mono;

/**
 * {@link ConversationSummaryRepository} on top of the shared document store. Summaries live in their
 * own collection so message documents stay append-only and replayable.
 */
@Component
public class DocumentConversationSummaryRepository implements ConversationSummaryRepository {

    private static final String COLLECTION = Collections.CONVERSATION_SUMMARIES;

    private final DocumentStore store;

    public DocumentConversationSummaryRepository(DocumentStore store) {
        this.store = store;
    }

    @Override
    public Mono<ConversationSummary> save(ConversationSummary summary) {
        return store.save(COLLECTION, summary.summaryId(), summary);
    }

    @Override
    public Mono<ConversationSummary> findLatest(String userId, String botId, String conversationId) {
        if (userId == null || userId.isBlank() || conversationId == null || conversationId.isBlank()) {
            return Mono.empty();
        }
        Map<String, Object> filter = new LinkedHashMap<>();
        filter.put("userId", userId);
        filter.put("conversationId", conversationId);
        if (botId != null && !botId.isBlank()) {
            filter.put("botId", botId);
        }
        return store.find(COLLECTION, filter, Map.of("updatedAt", -1), 1, 0,
                ConversationSummary.class).next();
    }
}
