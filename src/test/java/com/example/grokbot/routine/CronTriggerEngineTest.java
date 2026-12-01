package com.example.grokbot.routine;

import static org.assertj.core.api.Assertions.assertThat;

import com.example.grokbot.common.enums.TriggerType;
import com.example.grokbot.routine.domain.RoutineDefinition;
import com.example.grokbot.routine.trigger.CronTriggerEngine;
import java.time.Instant;
import java.util.Map;
import org.junit.jupiter.api.Test;

class CronTriggerEngineTest {

    private final CronTriggerEngine engine = new CronTriggerEngine();

    @Test
    void fiveFieldCronIsEvaluatedInRoutineTimezone() {
        RoutineDefinition shanghai = routine(TriggerType.CRON, "0 9 * * *", "Asia/Shanghai");
        Instant after = Instant.parse("2026-01-01T00:00:00Z");

        // 09:00 Asia/Shanghai == 01:00 UTC
        assertThat(engine.nextFireTime(shanghai, after)).isEqualTo(Instant.parse("2026-01-01T01:00:00Z"));
    }

    @Test
    void sameCronExpressionDiffersByTimezone() {
        Instant after = Instant.parse("2026-01-01T00:00:00Z");
        RoutineDefinition utc = routine(TriggerType.CRON, "0 9 * * *", "UTC");
        RoutineDefinition shanghai = routine(TriggerType.CRON, "0 9 * * *", "Asia/Shanghai");

        assertThat(engine.nextFireTime(utc, after)).isEqualTo(Instant.parse("2026-01-01T09:00:00Z"));
        assertThat(engine.nextFireTime(shanghai, after)).isEqualTo(Instant.parse("2026-01-01T01:00:00Z"));
    }

    @Test
    void sixFieldCronSupportsSeconds() {
        RoutineDefinition every30Seconds = routine(TriggerType.CRON, "*/30 * * * * *", "UTC");

        Instant next = engine.nextFireTime(every30Seconds, Instant.parse("2026-01-01T00:00:05Z"));

        assertThat(next).isEqualTo(Instant.parse("2026-01-01T00:00:30Z"));
        assertThat(engine.isValid(every30Seconds)).isTrue();
    }

    @Test
    void invalidCronIsRejected() {
        RoutineDefinition invalid = routine(TriggerType.CRON, "not a cron expression", "UTC");

        assertThat(engine.isValid(invalid)).isFalse();
        assertThat(engine.nextFireTime(invalid, Instant.parse("2026-01-01T00:00:00Z"))).isNull();
    }

    @Test
    void intervalAcceptsIsoSecondsAndShorthand() {
        Instant after = Instant.parse("2026-01-01T00:00:00Z");

        assertThat(engine.nextFireTime(routine(TriggerType.INTERVAL, "PT1H", "UTC"), after))
                .isEqualTo(Instant.parse("2026-01-01T01:00:00Z"));
        assertThat(engine.nextFireTime(routine(TriggerType.INTERVAL, "3600", "UTC"), after))
                .isEqualTo(Instant.parse("2026-01-01T01:00:00Z"));
        assertThat(engine.nextFireTime(routine(TriggerType.INTERVAL, "30m", "UTC"), after))
                .isEqualTo(Instant.parse("2026-01-01T00:30:00Z"));
        assertThat(engine.isValid(routine(TriggerType.INTERVAL, "0", "UTC"))).isFalse();
        assertThat(engine.isValid(routine(TriggerType.INTERVAL, "nonsense", "UTC"))).isFalse();
    }

    @Test
    void webhookTriggerHasNoNextFireTime() {
        RoutineDefinition webhook = routine(TriggerType.WEBHOOK, "secret-token", "UTC");

        assertThat(engine.nextFireTime(webhook, Instant.parse("2026-01-01T00:00:00Z"))).isNull();
        assertThat(engine.isValid(webhook)).isTrue();
    }

    @Test
    void eventRoutineMatchesJsonRules() {
        RoutineDefinition event = routine(TriggerType.EVENT,
                "{\"type\":\"github.push\",\"payload.action\":\"opened\"}", "UTC");

        assertThat(engine.matchesEvent(event, Map.of("type", "github.push", "payload",
                Map.of("action", "opened")))).isTrue();
        assertThat(engine.matchesEvent(event, Map.of("type", "github.push", "payload",
                Map.of("action", "closed")))).isFalse();
        assertThat(engine.matchesEvent(event, Map.of("type", "github.issue"))).isFalse();
    }

    @Test
    void eventRoutineMatchesKeyValueAndPlainForms() {
        RoutineDefinition keyValue = routine(TriggerType.EVENT, "type=slack.message,channel=C1", "UTC");
        assertThat(engine.matchesEvent(keyValue, Map.of("type", "slack.message", "channel", "C1")))
                .isTrue();
        assertThat(engine.matchesEvent(keyValue, Map.of("type", "slack.message", "channel", "C2")))
                .isFalse();

        RoutineDefinition plain = routine(TriggerType.EVENT, "github.pull_request", "UTC");
        assertThat(engine.matchesEvent(plain, Map.of("type", "github.pull_request"))).isTrue();
    }

    @Test
    void idempotencyKeyIsStablePerOccurrence() {
        RoutineDefinition routine = routine(TriggerType.CRON, "*/5 * * * * *", "UTC");
        Instant occurrence = Instant.parse("2026-01-01T00:00:05Z");

        String first = engine.idempotencyKey(routine, occurrence);
        String second = engine.idempotencyKey(routine, occurrence);
        String later = engine.idempotencyKey(routine, occurrence.plusSeconds(5));

        assertThat(first).isEqualTo(second);
        assertThat(first).isNotEqualTo(later);
        assertThat(first).startsWith("rt_test:CRON:");
    }

    private static RoutineDefinition routine(TriggerType type, String expression, String timezone) {
        return new RoutineDefinition("rt_test", "u1", "b1", "test routine", "skill-1", type,
                expression, timezone, Map.of(), true, Map.of(), null, null, null, Instant.now(),
                Instant.now());
    }
}
