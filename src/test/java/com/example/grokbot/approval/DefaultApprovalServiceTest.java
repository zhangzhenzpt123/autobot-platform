package com.example.grokbot.approval;

import static org.assertj.core.api.Assertions.assertThat;

import com.example.grokbot.approval.domain.ApprovalRequest;
import com.example.grokbot.approval.domain.ApprovalRule;
import com.example.grokbot.approval.repository.DocumentApprovalRepository;
import com.example.grokbot.approval.repository.DocumentApprovalRuleRepository;
import com.example.grokbot.common.enums.ApprovalDecision;
import com.example.grokbot.common.enums.PlatformEventType;
import com.example.grokbot.common.enums.RiskLevel;
import com.example.grokbot.common.error.ConflictException;
import com.example.grokbot.event.PlatformEventService;
import com.example.grokbot.event.domain.PlatformEvent;
import com.example.grokbot.infrastructure.config.AutoBotProperties;
import com.example.grokbot.infrastructure.persistence.InMemoryDocumentStore;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;

class DefaultApprovalServiceTest {

    private static final String USER = "u1";
    private static final String BOT = "b1";
    private static final Instant NOW = Instant.parse("2026-01-01T00:00:00Z");

    private DocumentApprovalRepository approvals;
    private DocumentApprovalRuleRepository rules;
    private AutoBotProperties properties;
    private DefaultApprovalService service;
    private RecordingEvents events;

    @BeforeEach
    void setUp() {
        InMemoryDocumentStore store = new InMemoryDocumentStore();
        approvals = new DocumentApprovalRepository(store);
        rules = new DocumentApprovalRuleRepository(store);
        properties = new AutoBotProperties();
        events = new RecordingEvents();
        Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);
        service = new DefaultApprovalService(approvals, rules, properties, Optional.of(events),
                Optional.of(clock));
    }

    @Test
    void requestPersistsPendingWithTtlAndEmitsEvent() {
        ApprovalRequest saved = service.request(request("shell.exec",
                Map.of("command", "git status"), null)).block();

        assertThat(saved).isNotNull();
        assertThat(saved.approvalId()).startsWith("appr_");
        assertThat(saved.status()).isEqualTo("PENDING");
        assertThat(saved.isPending()).isTrue();
        assertThat(saved.expiresAt()).isEqualTo(NOW.plus(Duration.ofMinutes(30)));
        assertThat(events.types).containsExactly(PlatformEventType.APPROVAL_REQUIRED);

        assertThat(service.pending(USER).block()).hasSize(1);
        assertThat(service.pending("other-user").block()).isEmpty();
    }

    @Test
    void allowOnceApprovesWithoutCreatingGrant() {
        ApprovalRequest saved = service.request(request("shell.exec",
                Map.of("command", "git status"), null)).block();

        ApprovalRequest decided = service.decide(saved.approvalId(), ApprovalDecision.ALLOW_ONCE,
                "alice").block();

        assertThat(decided.status()).isEqualTo("APPROVED");
        assertThat(decided.decision()).isEqualTo(ApprovalDecision.ALLOW_ONCE);
        assertThat(decided.decidedBy()).isEqualTo("alice");
        assertThat(decided.decidedAt()).isEqualTo(NOW);
        assertThat(service.pending(USER).block()).isEmpty();
        assertThat(service.hasActiveGrant(USER, BOT, "shell.exec",
                Map.of("command", "git status")).block()).isFalse();
    }

    @Test
    void denyRejectsWithoutGrant() {
        ApprovalRequest saved = service.request(request("shell.exec",
                Map.of("command", "git status"), null)).block();

        ApprovalRequest decided = service.decide(saved.approvalId(), ApprovalDecision.DENY,
                "alice").block();

        assertThat(decided.status()).isEqualTo("DENIED");
        assertThat(service.hasActiveGrant(USER, BOT, "shell.exec",
                Map.of("command", "git status")).block()).isFalse();
    }

    @Test
    void allowAlwaysCreatesNarrowCommandGrant() {
        ApprovalRequest saved = service.request(request("shell.exec",
                Map.of("command", "git status"), null)).block();

        service.decide(saved.approvalId(), ApprovalDecision.ALLOW_ALWAYS, "alice").block();

        assertThat(service.hasActiveGrant(USER, BOT, "shell.exec",
                Map.of("command", "git status")).block()).isTrue();
        // Different command is not covered by the grant.
        assertThat(service.hasActiveGrant(USER, BOT, "shell.exec",
                Map.of("command", "rm -rf build")).block()).isFalse();
        // Different tool is not covered.
        assertThat(service.hasActiveGrant(USER, BOT, "fs.write",
                Map.of("command", "git status")).block()).isFalse();
        // Different user is not covered.
        assertThat(service.hasActiveGrant("u2", BOT, "shell.exec",
                Map.of("command", "git status")).block()).isFalse();
        // Different bot of the same user is not covered by a bot-scoped grant.
        assertThat(service.hasActiveGrant(USER, "other-bot", "shell.exec",
                Map.of("command", "git status")).block()).isFalse();
    }

    @Test
    void allowAlwaysPathGrantIsScopedToDirectory() {
        String path = "/tmp/grokbot-grant/a.txt";
        ApprovalRequest saved = service.request(request("fs.write",
                Map.of("path", path, "content", "x"), null)).block();

        service.decide(saved.approvalId(), ApprovalDecision.ALLOW_ALWAYS, "alice").block();

        assertThat(service.hasActiveGrant(USER, BOT, "fs.write",
                Map.of("path", "/tmp/grokbot-grant/b.txt", "content", "y")).block()).isTrue();
        assertThat(service.hasActiveGrant(USER, BOT, "fs.write",
                Map.of("path", "/tmp/other-folder/b.txt", "content", "y")).block()).isFalse();
    }

    @Test
    void noArgumentGrantOnlyCoversEmptyArgumentInvocations() {
        ApprovalRequest saved = service.request(request("browser.screenshot", Map.of(), null)).block();
        service.decide(saved.approvalId(), ApprovalDecision.ALLOW_ALWAYS, "alice").block();

        assertThat(service.hasActiveGrant(USER, BOT, "browser.screenshot", Map.of()).block()).isTrue();
        assertThat(service.hasActiveGrant(USER, BOT, "browser.screenshot",
                Map.of("url", "https://example.com")).block()).isFalse();
    }

    @Test
    void expiredApprovalCannotBeDecided() {
        ApprovalRequest saved = service.request(request("shell.exec",
                Map.of("command", "git status"), NOW.minusSeconds(60))).block();

        StepVerifier.create(service.decide(saved.approvalId(), ApprovalDecision.ALLOW_ONCE, "alice"))
                .expectError(ConflictException.class)
                .verify();

        ApprovalRequest reloaded = service.get(saved.approvalId()).block();
        assertThat(reloaded).isNotNull();
        assertThat(reloaded.status()).isEqualTo("CANCELLED");
    }

    @Test
    void expirePendingCancelsExpiredRequestsAndDropsExpiredGrants() {
        service.request(request("shell.exec", Map.of("command", "git status"),
                NOW.minusSeconds(60))).block();
        service.request(request("shell.exec", Map.of("command", "git log"), null)).block();

        Integer expired = service.expirePending(NOW).block();

        assertThat(expired).isEqualTo(1);
        assertThat(service.pending(USER).block()).hasSize(1);
    }

    @Test
    void cancelMarksRequestCancelled() {
        ApprovalRequest saved = service.request(request("shell.exec",
                Map.of("command", "git status"), null)).block();

        ApprovalRequest cancelled = service.cancel(saved.approvalId()).block();

        assertThat(cancelled.status()).isEqualTo("CANCELLED");
        assertThat(service.pending(USER).block()).isEmpty();
        StepVerifier.create(service.cancel(saved.approvalId()))
                .expectError(ConflictException.class)
                .verify();
    }

    @Test
    void secondDecisionConflicts() {
        ApprovalRequest saved = service.request(request("shell.exec",
                Map.of("command", "git status"), null)).block();
        service.decide(saved.approvalId(), ApprovalDecision.ALLOW_ONCE, "alice").block();

        StepVerifier.create(service.decide(saved.approvalId(), ApprovalDecision.DENY, "bob"))
                .expectError(ConflictException.class)
                .verify();
    }

    private static ApprovalRequest request(String toolId, Map<String, Object> arguments,
            Instant expiresAt) {
        return new ApprovalRequest(null, USER, BOT, "t1", "r1", toolId, arguments, "unit test",
                RiskLevel.HIGH, null, null, null, expiresAt, null, null);
    }

    private static final class RecordingEvents implements PlatformEventService {

        private final List<PlatformEventType> types = new ArrayList<>();

        @Override
        public Mono<PlatformEvent> publish(PlatformEvent event) {
            types.add(event.eventType());
            return Mono.just(event);
        }

        @Override
        public Mono<PlatformEvent> emit(String userId, String botId, String taskId, String runId,
                String agentId, String parentAgentId, PlatformEventType type,
                Map<String, Object> payload) {
            types.add(type);
            return Mono.just(new PlatformEvent("evt_" + types.size(), types.size(), userId, botId,
                    taskId, runId, agentId, parentAgentId, type, payload, Instant.now()));
        }

        @Override
        public Flux<PlatformEvent> streamTask(String taskId, String lastEventId) {
            return Flux.empty();
        }

        @Override
        public Flux<PlatformEvent> streamUser(String userId, String lastEventId) {
            return Flux.empty();
        }
    }
    @Test
    void expiredGrantIsIgnored() {
        ApprovalRule expired = new ApprovalRule("rule_expired", USER, BOT, "shell.exec", null, null,
                List.of("git status"), Map.of(), NOW.minusSeconds(100), NOW.minusSeconds(10));
        rules.save(expired).block();

        assertThat(service.hasActiveGrant(USER, BOT, "shell.exec",
                Map.of("command", "git status")).block()).isFalse();
    }
}
