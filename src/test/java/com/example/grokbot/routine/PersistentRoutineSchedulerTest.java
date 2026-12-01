package com.example.grokbot.routine;

import static org.assertj.core.api.Assertions.assertThat;

import com.example.grokbot.common.enums.TriggerType;
import com.example.grokbot.infrastructure.config.AutoBotProperties;
import com.example.grokbot.infrastructure.persistence.InMemoryDocumentStore;
import com.example.grokbot.routine.domain.RoutineDefinition;
import com.example.grokbot.routine.repository.DocumentRoutineRepository;
import com.example.grokbot.routine.trigger.CronTriggerEngine;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import reactor.core.publisher.Mono;

class PersistentRoutineSchedulerTest {

    private static final Instant NOW = Instant.parse("2026-01-01T00:00:00Z");

    private DocumentRoutineRepository repository;
    private PersistentRoutineScheduler scheduler;
    private RecordingRunner runner;
    private MutableClock clock;

    @BeforeEach
    void setUp() {
        InMemoryDocumentStore store = new InMemoryDocumentStore();
        repository = new DocumentRoutineRepository(store);
        runner = new RecordingRunner();
        clock = new MutableClock(NOW);
        AutoBotProperties properties = new AutoBotProperties();
        scheduler = new PersistentRoutineScheduler(repository, new CronTriggerEngine(), runner,
                Optional.empty(), properties, Optional.of(clock));
    }

    @Test
    void schedulePersistsDefinitionAndNextFireTime() {
        RoutineDefinition routine = routine("rt_1", TriggerType.CRON, "*/5 * * * * *", true);

        scheduler.schedule(routine).block();

        RoutineDefinition saved = repository.findById("rt_1").block();
        assertThat(saved).isNotNull();
        assertThat(saved.enabled()).isTrue();
        assertThat(saved.nextTriggerAt()).isEqualTo(Instant.parse("2026-01-01T00:00:05Z"));
    }

    @Test
    void scheduleRejectsInvalidTriggerExpression() {
        RoutineDefinition invalid = routine("rt_1", TriggerType.CRON, "not a cron", true);

        org.assertj.core.api.Assertions.assertThatThrownBy(() -> scheduler.schedule(invalid).block())
                .isInstanceOf(com.example.grokbot.common.error.InvalidRequestException.class);
    }

    @Test
    void triggerDueFiresRoutineOnceAndAdvancesNextFireTime() {
        scheduler.schedule(routine("rt_1", TriggerType.CRON, "*/1 * * * * *", true)).block();
        clock.set(Instant.parse("2026-01-01T00:00:01Z"));

        Integer fired = scheduler.triggerDue(10).block();

        assertThat(fired).isEqualTo(1);
        assertThat(runner.calls).hasSize(1);
        assertThat(runner.calls.get(0).routineId()).isEqualTo("rt_1");
        assertThat(runner.calls.get(0).trigger()).isEqualTo("CRON");
        assertThat(runner.calls.get(0).idempotencyKey()).contains("rt_1:CRON:");
        RoutineDefinition saved = repository.findById("rt_1").block();
        assertThat(saved.nextTriggerAt()).isEqualTo(Instant.parse("2026-01-01T00:00:02Z"));
        assertThat(saved.lastTriggeredAt()).isEqualTo(Instant.parse("2026-01-01T00:00:01Z"));
    }

    @Test
    void triggerDueIsIdempotentAtTheSameInstant() {
        scheduler.schedule(routine("rt_1", TriggerType.CRON, "*/1 * * * * *", true)).block();
        clock.set(Instant.parse("2026-01-01T00:00:01Z"));

        assertThat(scheduler.triggerDue(10).block()).isEqualTo(1);
        assertThat(scheduler.triggerDue(10).block()).isEqualTo(0);
        assertThat(runner.calls).hasSize(1);
    }

    @Test
    void triggerDueIgnoresRoutinesThatAreNotDue() {
        scheduler.schedule(routine("rt_1", TriggerType.INTERVAL, "PT1H", true)).block();

        Integer fired = scheduler.triggerDue(10).block();

        assertThat(fired).isEqualTo(0);
        assertThat(runner.calls).isEmpty();
    }

    @Test
    void pauseAndResumeUpdateEnablement() {
        scheduler.schedule(routine("rt_1", TriggerType.CRON, "*/5 * * * * *", true)).block();

        scheduler.pause("rt_1").block();
        assertThat(repository.findById("rt_1").block().enabled()).isFalse();

        clock.set(Instant.parse("2026-01-01T00:01:00Z"));
        scheduler.resume("rt_1").block();
        RoutineDefinition resumed = repository.findById("rt_1").block();
        assertThat(resumed.enabled()).isTrue();
        assertThat(resumed.nextTriggerAt()).isAfterOrEqualTo(Instant.parse("2026-01-01T00:01:05Z"));
    }

    @Test
    void deleteRemovesDefinition() {
        scheduler.schedule(routine("rt_1", TriggerType.INTERVAL, "PT10M", true)).block();

        scheduler.delete("rt_1").block();

        assertThat(repository.findById("rt_1").block()).isNull();
    }

    @Test
    void refreshRecomputesMissingNextFireTime() {
        RoutineDefinition withoutNext = new RoutineDefinition("rt_1", "u1", "b1", "r", "s",
                TriggerType.CRON, "*/5 * * * * *", "UTC", Map.of(), true, Map.of(), null, null, null,
                NOW, NOW);
        repository.save(withoutNext).block();

        Integer updated = scheduler.refresh().block();

        assertThat(updated).isEqualTo(1);
        assertThat(repository.findById("rt_1").block().nextTriggerAt())
                .isEqualTo(Instant.parse("2026-01-01T00:00:05Z"));
    }

    private static RoutineDefinition routine(String id, TriggerType type, String expression,
            boolean enabled) {
        return new RoutineDefinition(id, "u1", "b1", "routine " + id, "skill-1", type, expression,
                "UTC", Map.of(), enabled, Map.of(), null, null, null, NOW, NOW);
    }

    private record RunCall(String routineId, String trigger, String idempotencyKey) {
    }

    private static final class RecordingRunner implements RoutineRunner {

        private final List<RunCall> calls = new ArrayList<>();
        private int counter;

        @Override
        public Mono<String> run(RoutineDefinition routine, String trigger, String idempotencyKey) {
            calls.add(new RunCall(routine.routineId(), trigger, idempotencyKey));
            return Mono.just("task_" + (++counter));
        }
    }

    private static final class MutableClock extends Clock {

        private Instant instant;

        private MutableClock(Instant instant) {
            this.instant = instant;
        }

        void set(Instant newInstant) {
            this.instant = newInstant;
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return instant;
        }
    }
}
