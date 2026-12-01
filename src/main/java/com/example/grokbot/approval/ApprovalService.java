package com.example.grokbot.approval;

import com.example.grokbot.approval.domain.ApprovalRequest;
import com.example.grokbot.common.enums.ApprovalDecision;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import reactor.core.publisher.Mono;

/** Approval center: request, query, decide and expire approvals. */
public interface ApprovalService {

    Mono<ApprovalRequest> request(ApprovalRequest command);

    Mono<ApprovalRequest> decide(String approvalId, ApprovalDecision decision, String decidedBy);

    Mono<ApprovalRequest> get(String approvalId);

    Mono<List<ApprovalRequest>> pending(String userId);

    Mono<ApprovalRequest> cancel(String approvalId);

    Mono<Integer> expirePending(Instant now);

    /** Find an active scoped grant matching the invocation (used by Auto Review). */
    Mono<Boolean> hasActiveGrant(String userId, String botId, String toolId,
            Map<String, Object> arguments);
}
