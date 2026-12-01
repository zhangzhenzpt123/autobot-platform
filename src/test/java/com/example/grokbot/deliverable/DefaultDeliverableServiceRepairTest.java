package com.example.grokbot.deliverable;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.example.grokbot.artifact.ArtifactService;
import com.example.grokbot.artifact.domain.Artifact;
import com.example.grokbot.common.enums.PlatformEventType;
import com.example.grokbot.common.error.InvalidRequestException;
import com.example.grokbot.deliverable.generator.TemplateDeliverableGenerator;
import com.example.grokbot.deliverable.repair.DeliverableRepairService;
import com.example.grokbot.deliverable.routing.BotRouter;
import com.example.grokbot.event.PlatformEventService;
import com.example.grokbot.event.domain.PlatformEvent;
import com.example.grokbot.infrastructure.config.AutoBotProperties;
import java.time.Clock;
import java.time.Instant;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

class DefaultDeliverableServiceRepairTest {

    private static final String INVALID_MERMAID = """
            flowchart TD
              subgraph X
                A --> B
            """;

    private static final String REPAIRED_MERMAID = """
            flowchart TD
              A["开始"] --> B["结束"]
              B --> C["完成"]
            """;

    private ArtifactService artifacts;
    private PlatformEventService events;
    private DeliverableRepairService repair;
    private AutoBotProperties properties;
    private DefaultDeliverableService service;

    @BeforeEach
    void setUp() {
        artifacts = mock(ArtifactService.class);
        events = mock(PlatformEventService.class);
        repair = mock(DeliverableRepairService.class);
        properties = new AutoBotProperties();
        properties.getDeliverable().getRepair().setMaxAttempts(2);

        when(events.emit(any(), any(), any(), any(), any(), any(), any(), any()))
                .thenAnswer(invocation -> {
                    PlatformEventType type = invocation.getArgument(6);
                    Map<String, Object> payload = invocation.getArgument(7);
                    return Mono.just(new PlatformEvent("evt", 1, "user", null, null, null, null,
                            null, type, payload, Instant.now()));
                });
        when(artifacts.findByTask(any(), any())).thenReturn(Flux.empty());
        when(artifacts.create(any())).thenAnswer(invocation -> {
            ArtifactService.ArtifactCreateCommand command = invocation.getArgument(0);
            return Mono.just(new Artifact("art_1", command.userId(), command.botId(),
                    command.taskId(), command.runId(), command.name(), command.mimeType(),
                    command.type(), command.content().length, "key", 1, null,
                    command.metadata(), Instant.now(), Instant.now()));
        });

        service = new DefaultDeliverableService(new TemplateDeliverableGenerator(), artifacts,
                mock(BuiltinBotService.class), mock(BotRouter.class), events, Clock.systemUTC(),
                repair, properties);
    }

    @Test
    void repairsAnInvalidDeliverableBeforePersisting() {
        when(repair.available()).thenReturn(true);
        when(repair.repair(any())).thenReturn(Mono.just(
                new DeliverableRepairService.RepairResult(REPAIRED_MERMAID,
                        REPAIRED_MERMAID.length())));

        DeliverableResult result = service.generate(request(INVALID_MERMAID)).block();

        assertThat(result).isNotNull();
        assertThat(result.artifactId()).isEqualTo("art_1");
        assertThat(result.format()).isEqualTo("mermaid");

        ArgumentCaptor<DeliverableRepairService.RepairRequest> repairRequest =
                ArgumentCaptor.forClass(DeliverableRepairService.RepairRequest.class);
        verify(repair, times(1)).repair(repairRequest.capture());
        assertThat(repairRequest.getValue().format()).isEqualTo(DeliverableFormat.MERMAID);
        assertThat(repairRequest.getValue().source()).contains("subgraph X");
        assertThat(repairRequest.getValue().issues()).isNotEmpty();
        assertThat(repairRequest.getValue().issues().get(0)).contains("never closed");

        ArgumentCaptor<ArtifactService.ArtifactCreateCommand> created =
                ArgumentCaptor.forClass(ArtifactService.ArtifactCreateCommand.class);
        verify(artifacts).create(created.capture());
        Map<String, Object> metadata = created.getValue().metadata();
        assertThat(metadata).containsEntry("repairAttempts", 1).containsEntry("repaired", true);
        assertThat(((Number) metadata.get("qualityScore")).intValue()).isGreaterThanOrEqualTo(70);
    }

    @Test
    void keepsFailingWhenNoRepairModelIsConfigured() {
        when(repair.available()).thenReturn(false);

        assertThatThrownBy(() -> service.generate(request(INVALID_MERMAID)).block())
                .isInstanceOf(InvalidRequestException.class)
                .hasMessageContaining("mermaid");

        verify(repair, never()).repair(any());
        verify(artifacts, never()).create(any());
    }

    @Test
    void capsRepairAttemptsAndSurfacesTheValidationError() {
        when(repair.available()).thenReturn(true);
        when(repair.repair(any())).thenReturn(Mono.just(
                new DeliverableRepairService.RepairResult(INVALID_MERMAID,
                        INVALID_MERMAID.length())));

        assertThatThrownBy(() -> service.generate(request(INVALID_MERMAID)).block())
                .isInstanceOf(InvalidRequestException.class);

        verify(repair, times(2)).repair(any());
        verify(artifacts, never()).create(any());
    }

    @Test
    void doesNotRepairAValidHighQualityDocument() {
        when(repair.available()).thenReturn(true);

        DeliverableResult result = service.generate(request(REPAIRED_MERMAID)).block();

        assertThat(result).isNotNull();
        verify(repair, never()).repair(any());
        ArgumentCaptor<ArtifactService.ArtifactCreateCommand> created =
                ArgumentCaptor.forClass(ArtifactService.ArtifactCreateCommand.class);
        verify(artifacts).create(created.capture());
        assertThat(created.getValue().metadata()).containsEntry("repairAttempts", 0);
    }

    private DeliverableRequest request(String source) {
        return new DeliverableRequest("user", "bot", null, DeliverableFormat.MERMAID,
                "登录时序", "画一张登录时序图", source, Map.of());
    }
}
