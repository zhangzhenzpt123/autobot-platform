package com.example.grokbot.approval;

import static org.assertj.core.api.Assertions.assertThat;

import com.example.grokbot.agent.runtime.LlmGateway;
import com.example.grokbot.approval.domain.ApprovalRequest;
import com.example.grokbot.approval.policy.PolicySettings;
import com.example.grokbot.common.enums.RiskLevel;
import com.example.grokbot.infrastructure.config.AutoBotProperties;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

class DefaultAutoReviewTest {

    private final PolicySettings settings = new PolicySettings(
            List.of(Path.of(System.getProperty("java.io.tmpdir")).toAbsolutePath().normalize()));
    private final AutoBotProperties properties = new AutoBotProperties();

    @Test
    void deterministicFallbackEscalatesCriticalRequests() {
        DefaultAutoReview review = new DefaultAutoReview(Optional.empty(), settings, properties,
                Optional.empty());

        AutoReview.ReviewVerdict verdict = review.review(request("shell.exec",
                Map.of("command", "rm -rf /"), RiskLevel.CRITICAL)).block();

        assertThat(verdict).isNotNull();
        assertThat(verdict.risk()).isEqualTo(RiskLevel.CRITICAL);
        assertThat(verdict.requiresApproval()).isTrue();
        assertThat(verdict.reason()).contains("recursive delete");
    }

    @Test
    void modelCannotDowngradeCriticalRisk() {
        FakeGateway gateway = new FakeGateway(
                "{\"risk\":\"LOW\",\"requiresApproval\":false,\"reason\":\"looks fine\"}", true);
        DefaultAutoReview review = new DefaultAutoReview(Optional.of(gateway), settings, properties,
                Optional.empty());

        AutoReview.ReviewVerdict verdict = review.review(request("shell.exec",
                Map.of("command", "echo hello"), RiskLevel.CRITICAL)).block();

        assertThat(verdict).isNotNull();
        assertThat(verdict.risk()).isEqualTo(RiskLevel.CRITICAL);
        assertThat(verdict.requiresApproval()).isTrue();
        assertThat(gateway.calls).isEqualTo(1);
        assertThat(verdict.reason()).contains("model review");
    }

    @Test
    void modelCanEscalateRiskAndRequireApproval() {
        FakeGateway gateway = new FakeGateway(
                "{\"risk\":\"CRITICAL\",\"requiresApproval\":true,\"reason\":\"exfiltrates data\"}",
                true);
        DefaultAutoReview review = new DefaultAutoReview(Optional.of(gateway), settings, properties,
                Optional.empty());

        AutoReview.ReviewVerdict verdict = review.review(request("http.fetch",
                Map.of("url", "https://example.com"), RiskLevel.MEDIUM)).block();

        assertThat(verdict).isNotNull();
        assertThat(verdict.risk()).isEqualTo(RiskLevel.CRITICAL);
        assertThat(verdict.requiresApproval()).isTrue();
        assertThat(verdict.reason()).contains("exfiltrates data");
    }

    @Test
    void invalidModelJsonFallsBackToRules() {
        FakeGateway gateway = new FakeGateway("sorry, I cannot answer that", true);
        DefaultAutoReview review = new DefaultAutoReview(Optional.of(gateway), settings, properties,
                Optional.empty());

        AutoReview.ReviewVerdict verdict = review.review(request("shell.exec",
                Map.of("command", "sudo rm -rf ./build"), RiskLevel.HIGH)).block();

        assertThat(verdict).isNotNull();
        assertThat(verdict.risk()).isEqualTo(RiskLevel.HIGH);
        assertThat(verdict.requiresApproval()).isTrue();
        assertThat(verdict.reason()).contains("deterministic review");
    }

    @Test
    void unavailableGatewayUsesDeterministicRules() {
        FakeGateway gateway = new FakeGateway("{}", false);
        DefaultAutoReview review = new DefaultAutoReview(Optional.of(gateway), settings, properties,
                Optional.empty());

        AutoReview.ReviewVerdict verdict = review.review(request("shell.exec",
                Map.of("command", "cat ~/.aws/credentials"), RiskLevel.MEDIUM)).block();

        assertThat(verdict).isNotNull();
        assertThat(verdict.risk()).isEqualTo(RiskLevel.HIGH);
        assertThat(verdict.requiresApproval()).isTrue();
        assertThat(gateway.calls).isZero();
    }

    private static ApprovalRequest request(String toolId, Map<String, Object> arguments,
            RiskLevel risk) {
        return new ApprovalRequest("appr_1", "u1", "b1", "t1", "r1", toolId, arguments, "test", risk,
                "PENDING", null, null, Instant.now().plusSeconds(600), Instant.now(), null);
    }

    private static final class FakeGateway implements LlmGateway {

        private final String json;
        private final boolean available;
        private int calls;

        private FakeGateway(String json, boolean available) {
            this.json = json;
            this.available = available;
        }

        @Override
        public Mono<LlmResponse> complete(LlmRequest request) {
            calls++;
            return Mono.just(new LlmResponse(json, "fake-model", Map.of()));
        }

        @Override
        public Flux<String> stream(LlmRequest request) {
            return Flux.just(json);
        }

        @Override
        public String provider() {
            return "fake";
        }

        @Override
        public boolean available() {
            return available;
        }
    }
}
