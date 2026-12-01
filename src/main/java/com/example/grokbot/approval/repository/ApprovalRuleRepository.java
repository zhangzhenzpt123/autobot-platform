package com.example.grokbot.approval.repository;

import com.example.grokbot.approval.domain.ApprovalRule;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

/** Persistence port for scoped grants. */
public interface ApprovalRuleRepository {

    Mono<ApprovalRule> save(ApprovalRule rule);

    Flux<ApprovalRule> findActive(String userId, String botId, String toolId, java.time.Instant now);

    Mono<Long> deleteExpired(java.time.Instant now);
}
