package com.example.grokbot.deliverable.repair;

import static org.assertj.core.api.Assertions.assertThat;

import com.example.grokbot.agent.runtime.LlmGateway;
import com.example.grokbot.deliverable.DeliverableFormat;
import com.example.grokbot.infrastructure.config.AutoBotProperties;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;

class DeliverableRepairServiceTest {

    private static final String VALID_MERMAID = """
            flowchart TD
              A["开始"] --> B["结束"]
            """;

    @Test
    void asksTheModelForAFullCorrectedDocument() {
        StubGateway gateway = new StubGateway("deepseek", true,
                Flux.just("Here is the fixed diagram:\n", "```mermaid\n" + VALID_MERMAID
                        + "```\nHope this helps."));
        var service = new DeliverableRepairService(provider(gateway), new AutoBotProperties());

        var result = service.repair(new DeliverableRepairService.RepairRequest(
                DeliverableFormat.MERMAID, "登录时序", "画一张登录时序图",
                "flowchart TD\n  subgraph X\n  A --> B", List.of(
                        "[error] line 2: subgraph is never closed with 'end' -> Add 'end'"),
                "u1", "b1", "t1")).block();

        assertThat(result).isNotNull();
        assertThat(result.source()).isEqualTo(VALID_MERMAID.strip());
        assertThat(result.source()).doesNotContain("```", "Hope this helps");
        assertThat(gateway.lastRequest).isNotNull();
        assertThat(gateway.lastRequest.userPrompt())
                .contains("Close every subgraph")
                .contains("subgraph is never closed")
                .contains("Deliverable format: mermaid");
        assertThat(gateway.lastRequest.systemPrompt()).contains("REPAIR engine");
        assertThat(gateway.lastRequest.options())
                .containsEntry("purpose", "deliverable-repair")
                .containsEntry("userId", "u1")
                .containsEntry("botId", "b1")
                .containsEntry("taskId", "t1");
    }

    @Test
    void staysUnavailableForDeterministicOrBrokenGateways() {
        var deterministic = new DeliverableRepairService(
                provider(new StubGateway("deterministic", true, Flux.just("x"))),
                new AutoBotProperties());
        assertThat(deterministic.available()).isFalse();
        StepVerifier.create(deterministic.repair(new DeliverableRepairService.RepairRequest(
                        DeliverableFormat.MERMAID, "t", "g", "flowchart TD\n A-->B", List.of())))
                .verifyComplete();

        StubGateway failing = new StubGateway("deepseek", true,
                Flux.error(new IllegalStateException("model down")));
        var service = new DeliverableRepairService(provider(failing), new AutoBotProperties());
        StepVerifier.create(service.repair(new DeliverableRepairService.RepairRequest(
                        DeliverableFormat.MERMAID, "t", "g", "flowchart TD\n A-->B", List.of())))
                .verifyComplete();
    }

    @Test
    void normalisesMarkupWrappedInProse() {
        assertThat(DeliverableRepairService.sanitize(DeliverableFormat.SVG,
                "Sure! Here is the SVG:\n<svg viewBox=\"0 0 10 10\"><rect/></svg>\nDone."))
                .isEqualTo("<svg viewBox=\"0 0 10 10\"><rect/></svg>");

        assertThat(DeliverableRepairService.sanitize(DeliverableFormat.MINDMAP,
                "Result:\n{\"type\":\"mindmap\",\"root\":{\"id\":\"r\",\"title\":\"T\"}}\n"))
                .isEqualTo("{\"type\":\"mindmap\",\"root\":{\"id\":\"r\",\"title\":\"T\"}}");

        assertThat(DeliverableRepairService.sanitize(DeliverableFormat.DRAWIO,
                "<mxfile><diagram/></mxfile>trailing"))
                .isEqualTo("<mxfile><diagram/></mxfile>");
    }

    private static org.springframework.beans.factory.ObjectProvider<LlmGateway> provider(
            LlmGateway gateway) {
        return new org.springframework.beans.factory.ObjectProvider<>() {
            @Override
            public LlmGateway getObject() {
                return gateway;
            }

            @Override
            public LlmGateway getObject(Object... args) {
                return gateway;
            }

            @Override
            public LlmGateway getIfAvailable() {
                return gateway;
            }

            @Override
            public LlmGateway getIfUnique() {
                return gateway;
            }
        };
    }

    private static final class StubGateway implements LlmGateway {

        private final String provider;
        private final boolean available;
        private final Flux<String> chunks;
        private LlmRequest lastRequest;

        private StubGateway(String provider, boolean available, Flux<String> chunks) {
            this.provider = provider;
            this.available = available;
            this.chunks = chunks;
        }

        @Override
        public Mono<LlmResponse> complete(LlmRequest request) {
            lastRequest = request;
            return Mono.just(new LlmResponse("", "stub", Map.of()));
        }

        @Override
        public Flux<String> stream(LlmRequest request) {
            lastRequest = request;
            return chunks;
        }

        @Override
        public String provider() {
            return provider;
        }

        @Override
        public boolean available() {
            return available;
        }
    }
}
