package com.example.grokbot.routine.trigger;

import com.example.grokbot.common.enums.TriggerType;
import com.example.grokbot.routine.TriggerEngine;
import com.example.grokbot.routine.domain.RoutineDefinition;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.springframework.scheduling.support.CronExpression;
import org.springframework.stereotype.Component;

/**
 * Default trigger engine.
 *
 * <ul>
 *   <li>CRON: 5 field (standard unix, seconds default to 0) or 6 field (seconds first) Spring
 *       {@link CronExpression}, evaluated in the routine timezone.</li>
 *   <li>INTERVAL: ISO-8601 duration ({@code PT1H}) or plain seconds ({@code 3600}) / shorthand
 *       ({@code 30s}, {@code 5m}, {@code 1h}, {@code 1d}).</li>
 *   <li>WEBHOOK: no periodic fire time; the trigger expression is the webhook token.</li>
 *   <li>EVENT: no periodic fire time; the trigger expression is a match map (JSON object or
 *       {@code key=value} pairs).</li>
 * </ul>
 */
@Component
public class CronTriggerEngine implements TriggerEngine {

    private static final ZoneId FALLBACK_ZONE = ZoneOffset.UTC;

    @Override
    public Instant nextFireTime(RoutineDefinition routine, Instant after) {
        if (routine == null || routine.triggerType() == null) {
            return null;
        }
        Instant base = after == null ? Instant.now() : after;
        return switch (routine.triggerType()) {
            case CRON -> {
                CronExpression expression = parseCron(routine.triggerExpression());
                if (expression == null) {
                    yield null;
                }
                ZonedDateTime next = expression.next(base.atZone(zone(routine.timezone())));
                yield next == null ? null : next.toInstant();
            }
            case INTERVAL -> {
                Duration interval = parseInterval(routine.triggerExpression());
                yield interval == null ? null : base.plus(interval);
            }
            case WEBHOOK, EVENT -> null;
        };
    }

    @Override
    public boolean isValid(RoutineDefinition routine) {
        if (routine == null || routine.triggerType() == null) {
            return false;
        }
        return switch (routine.triggerType()) {
            case CRON -> parseCron(routine.triggerExpression()) != null;
            case INTERVAL -> parseInterval(routine.triggerExpression()) != null;
            case WEBHOOK -> routine.triggerExpression() == null
                    || routine.triggerExpression().isBlank()
                    || routine.triggerExpression().strip().matches("[A-Za-z0-9._:\\-]{1,512}");
            case EVENT -> routine.triggerExpression() != null && !routine.triggerExpression().isBlank();
        };
    }

    @Override
    public boolean matchesEvent(RoutineDefinition routine, Map<String, Object> event) {
        if (routine == null || routine.triggerType() != TriggerType.EVENT || event == null) {
            return false;
        }
        Map<String, String> rules = parseEventRules(routine.triggerExpression());
        if (rules.isEmpty()) {
            return false;
        }
        for (Map.Entry<String, String> rule : rules.entrySet()) {
            if (!matchesRule(rule.getKey(), rule.getValue(), event)) {
                return false;
            }
        }
        return true;
    }

    @Override
    public String idempotencyKey(RoutineDefinition routine, Instant scheduledAt) {
        if (routine == null || routine.routineId() == null) {
            return "routine:invalid";
        }
        String occurrence = scheduledAt == null ? "manual" : Long.toString(scheduledAt.toEpochMilli());
        return routine.routineId() + ":" + (routine.triggerType() == null ? "UNKNOWN" : routine.triggerType())
                + ":" + occurrence;
    }

    /** Parse a 5 or 6 field cron expression. */
    public static CronExpression parseCron(String expression) {
        if (expression == null || expression.isBlank()) {
            return null;
        }
        String normalized = expression.strip().replaceAll("\\s+", " ");
        String[] fields = normalized.split(" ");
        String springExpression;
        if (fields.length == 5) {
            springExpression = "0 " + normalized;
        } else if (fields.length == 6) {
            springExpression = normalized;
        } else {
            return null;
        }
        try {
            return CronExpression.parse(springExpression);
        } catch (IllegalArgumentException ex) {
            return null;
        }
    }

    /** Parse an interval expression, returns null when invalid or non positive. */
    public static Duration parseInterval(String expression) {
        if (expression == null || expression.isBlank()) {
            return null;
        }
        String value = expression.strip().toLowerCase(Locale.ROOT);
        try {
            Duration duration;
            if (value.matches("\\d+")) {
                duration = Duration.ofSeconds(Long.parseLong(value));
            } else if (value.matches("\\d+[smhd]")) {
                long amount = Long.parseLong(value.substring(0, value.length() - 1));
                duration = switch (value.charAt(value.length() - 1)) {
                    case 's' -> Duration.ofSeconds(amount);
                    case 'm' -> Duration.ofMinutes(amount);
                    case 'h' -> Duration.ofHours(amount);
                    case 'd' -> Duration.ofDays(amount);
                    default -> null;
                };
            } else {
                duration = Duration.parse(value.toUpperCase(Locale.ROOT));
            }
            return duration == null || duration.isZero() || duration.isNegative() ? null : duration;
        } catch (RuntimeException ex) {
            return null;
        }
    }

    private static ZoneId zone(String timezone) {
        if (timezone == null || timezone.isBlank()) {
            return FALLBACK_ZONE;
        }
        try {
            return ZoneId.of(timezone.strip());
        } catch (RuntimeException ex) {
            return FALLBACK_ZONE;
        }
    }

    /**
     * Parse EVENT rules. Supports a JSON object ({@code {"type":"github.push"}}) or simple
     * {@code key=value} pairs separated by commas, ampersands or semicolons.
     */
    public static Map<String, String> parseEventRules(String expression) {
        Map<String, String> rules = new LinkedHashMap<>();
        if (expression == null || expression.isBlank()) {
            return rules;
        }
        String trimmed = expression.strip();
        if (trimmed.startsWith("{")) {
            try {
                com.fasterxml.jackson.databind.JsonNode node = com.example.grokbot.common.util.JsonUtils.read(trimmed);
                node.fields().forEachRemaining(entry -> {
                    if (entry.getValue().isValueNode()) {
                        rules.put(entry.getKey(), entry.getValue().asText());
                    }
                });
                return rules;
            } catch (RuntimeException ex) {
                return rules;
            }
        }
        for (String pair : trimmed.split("[,&;]")) {
            String candidate = pair.strip();
            if (candidate.isBlank()) {
                continue;
            }
            int separator = candidate.indexOf('=');
            if (separator <= 0) {
                rules.put("type", candidate);
            } else {
                rules.put(candidate.substring(0, separator).strip(),
                        candidate.substring(separator + 1).strip());
            }
        }
        return rules;
    }

    @SuppressWarnings("unchecked")
    private static boolean matchesRule(String path, String expected, Map<String, Object> event) {
        Object value = readPath(event, path);
        if ("*".equals(expected)) {
            return value != null;
        }
        boolean negated = expected.startsWith("!");
        String wanted = negated ? expected.substring(1) : expected;
        boolean matched = false;
        if (value instanceof Collection<?> collection) {
            for (Object item : collection) {
                if (item != null && String.valueOf(item).equalsIgnoreCase(wanted)) {
                    matched = true;
                    break;
                }
            }
        } else if (value != null) {
            matched = String.valueOf(value).equalsIgnoreCase(wanted);
        }
        return negated != matched;
    }

    private static Object readPath(Map<String, Object> event, String path) {
        Object current = event;
        List<String> segments = new ArrayList<>(List.of(path.split("\\.")));
        for (String segment : segments) {
            if (!(current instanceof Map<?, ?> map)) {
                return null;
            }
            current = map.get(segment);
        }
        return current;
    }
}
