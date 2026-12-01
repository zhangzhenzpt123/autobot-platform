package com.example.grokbot.approval.repository;

import com.example.grokbot.approval.domain.ApprovalRule;
import com.example.grokbot.common.persistence.Collections;
import com.example.grokbot.infrastructure.persistence.DocumentStore;
import java.time.Instant;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

/** {@link ApprovalRuleRepository} backed by the shared {@link DocumentStore}. */
@Component
public class DocumentApprovalRuleRepository implements ApprovalRuleRepository {

    private static final int LIMIT = 200;

    private final DocumentStore store;

    public DocumentApprovalRuleRepository(DocumentStore store) {
        this.store = store;
    }

    @Override
    public Mono<ApprovalRule> save(ApprovalRule rule) {
        return store.save(Collections.APPROVAL_RULES, rule.ruleId(), rule);
    }

    @Override
    public Flux<ApprovalRule> findActive(String userId, String botId, String toolId, Instant now) {
        Map<String, Object> filter = new LinkedHashMap<>();
        filter.put("userId", userId);
        if (toolId != null && !toolId.isBlank()) {
            filter.put("toolId", toolId);
        }
        // A grant created for a specific bot only covers that bot; a user wide grant (botId null)
        // covers any bot of the user.
        filter.put("botId", Map.of("$in", botId == null || botId.isBlank()
                ? java.util.Collections.singletonList(null)
                : Arrays.asList(botId, null)));
        filter.put("$or", List.of(
                Map.of("expiresAt", Map.of("$exists", false)),
                Map.of("expiresAt", Map.of("$gt", now))));
        return store.find(Collections.APPROVAL_RULES, filter, Map.of("createdAt", -1), LIMIT, 0,
                ApprovalRule.class);
    }

    @Override
    public Mono<Long> deleteExpired(Instant now) {
        Map<String, Object> expires = new LinkedHashMap<>();
        expires.put("$lt", now);
        expires.put("$ne", null);
        return store.delete(Collections.APPROVAL_RULES, Map.of("expiresAt", expires));
    }
}
