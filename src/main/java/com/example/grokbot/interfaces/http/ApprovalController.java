package com.example.grokbot.interfaces.http;

import com.example.grokbot.approval.ApprovalService;
import com.example.grokbot.approval.domain.ApprovalRequest;
import com.example.grokbot.common.enums.ApprovalDecision;
import com.example.grokbot.common.security.TenantContext;
import com.example.grokbot.common.util.PageResult;
import com.example.grokbot.interfaces.http.dto.ApprovalDecisionRequest;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Mono;

/** Human-in-the-loop approval center API. */
@RestController
@RequestMapping("/v1/approvals")
public class ApprovalController {

    private final ApprovalService approvalService;

    public ApprovalController(ApprovalService approvalService) {
        this.approvalService = approvalService;
    }

    @GetMapping
    public Mono<PageResult<ApprovalRequest>> pending() {
        return TenantContext.userId()
                .flatMap(userId -> approvalService.pending(userId).map(PageResult::of));
    }

    @GetMapping("/{approvalId}")
    public Mono<ApprovalRequest> get(@PathVariable String approvalId) {
        return approvalService.get(approvalId);
    }

    @PostMapping("/{approvalId}/decision")
    public Mono<ApprovalRequest> decide(@PathVariable String approvalId,
            @RequestBody ApprovalDecisionRequest request) {
        ApprovalDecision decision = ApprovalDecision.valueOf(request.decision().toUpperCase());
        String decidedBy = request.decidedBy() == null ? "user" : request.decidedBy();
        return approvalService.decide(approvalId, decision, decidedBy);
    }
}
