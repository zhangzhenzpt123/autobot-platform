package com.example.grokbot.approval.repository;

import com.example.grokbot.approval.domain.ApprovalRequest;
import com.example.grokbot.common.persistence.Collections;
import com.example.grokbot.infrastructure.persistence.DocumentStore;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

/** {@link ApprovalRepository} backed by the shared {@link DocumentStore} (collection {@code approvals}). */
@Component
public class DocumentApprovalRepository implements ApprovalRepository {

    private static final String PENDING = "PENDING";
    private static final String CANCELLED = "CANCELLED";

    private final DocumentStore store;

    public DocumentApprovalRepository(DocumentStore store) {
        this.store = store;
    }

    @Override
    public Mono<ApprovalRequest> save(ApprovalRequest request) {
        return store.save(Collections.APPROVALS, request.approvalId(), request);
    }

    @Override
    public Mono<ApprovalRequest> findById(String approvalId) {
        return store.findById(Collections.APPROVALS, approvalId, ApprovalRequest.class)
                .flatMap(optional -> optional.map(Mono::just).orElseGet(Mono::empty));
    }

    @Override
    public Mono<ApprovalRequest> findById(String userId, String approvalId) {
        return findById(approvalId)
                .filter(request -> userId != null && userId.equals(request.userId()));
    }

    @Override
    public Flux<ApprovalRequest> findPending(String userId, int limit) {
        Map<String, Object> filter = new LinkedHashMap<>();
        filter.put("userId", userId);
        filter.put("status", PENDING);
        return store.find(Collections.APPROVALS, filter, Map.of("createdAt", 1),
                bounded(limit), 0, ApprovalRequest.class);
    }

    @Override
    public Flux<ApprovalRequest> findExpired(Instant now, int limit) {
        Map<String, Object> filter = new LinkedHashMap<>();
        filter.put("status", PENDING);
        Map<String, Object> expires = new LinkedHashMap<>();
        expires.put("$lt", now);
        expires.put("$ne", null);
        filter.put("expiresAt", expires);
        return store.find(Collections.APPROVALS, filter, Map.of("expiresAt", 1),
                bounded(limit), 0, ApprovalRequest.class);
    }

    @Override
    public Mono<Boolean> markDecided(String approvalId, String decision, String decidedBy, Instant now) {
        Map<String, Object> set = new LinkedHashMap<>();
        set.put("status", "DENY".equalsIgnoreCase(decision) ? "DENIED" : "APPROVED");
        set.put("decision", decision);
        set.put("decidedBy", decidedBy);
        set.put("decidedAt", now);
        return store.updateFirst(Collections.APPROVALS,
                pendingFilter(approvalId), Map.of("$set", set));
    }

    @Override
    public Mono<Boolean> cancel(String approvalId, Instant now) {
        Map<String, Object> set = new LinkedHashMap<>();
        set.put("status", CANCELLED);
        set.put("decidedAt", now);
        return store.updateFirst(Collections.APPROVALS,
                pendingFilter(approvalId), Map.of("$set", set));
    }

    private static Map<String, Object> pendingFilter(String approvalId) {
        Map<String, Object> filter = new LinkedHashMap<>();
        filter.put("approvalId", approvalId);
        filter.put("status", PENDING);
        return filter;
    }

    private static int bounded(int limit) {
        return limit <= 0 ? 200 : Math.min(limit, 500);
    }
}
