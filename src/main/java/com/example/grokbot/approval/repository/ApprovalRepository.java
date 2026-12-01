package com.example.grokbot.approval.repository;

import com.example.grokbot.approval.domain.ApprovalRequest;
import java.time.Instant;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

/** Persistence port for approvals. */
public interface ApprovalRepository {

    Mono<ApprovalRequest> save(ApprovalRequest request);

    Mono<ApprovalRequest> findById(String approvalId);

    Mono<ApprovalRequest> findById(String userId, String approvalId);

    Flux<ApprovalRequest> findPending(String userId, int limit);

    Flux<ApprovalRequest> findExpired(Instant now, int limit);

    Mono<Boolean> markDecided(String approvalId, String decision, String decidedBy, Instant now);

    Mono<Boolean> cancel(String approvalId, Instant now);
}
