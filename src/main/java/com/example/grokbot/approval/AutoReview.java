package com.example.grokbot.approval;

import com.example.grokbot.approval.domain.ApprovalRequest;
import com.example.grokbot.common.enums.RiskLevel;
import reactor.core.publisher.Mono;

/** Independent model based review layer evaluated before high risk actions. */
public interface AutoReview {

    Mono<ReviewVerdict> review(ApprovalRequest request);

    record ReviewVerdict(RiskLevel risk, boolean requiresApproval, String reason) {
    }
}
