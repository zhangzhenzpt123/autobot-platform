package com.example.grokbot.routine;

import com.example.grokbot.common.enums.TriggerType;
import com.example.grokbot.common.error.ConflictException;
import com.example.grokbot.common.error.InvalidRequestException;
import com.example.grokbot.common.error.NotFoundException;
import com.example.grokbot.common.error.PolicyDeniedException;
import com.example.grokbot.common.util.JsonUtils;
import com.example.grokbot.infrastructure.config.AutoBotProperties;
import com.example.grokbot.routine.domain.RoutineDefinition;
import com.example.grokbot.routine.repository.RoutineRepository;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Mono;

/**
 * Verifies and dispatches inbound webhook triggers.
 *
 * <p>Token verification accepts either the routine's {@code triggerExpression} (the value the user
 * configured) or an HMAC-SHA256 signature {@code routineId + "." + hmac(secret, routineId)} where the
 * secret is {@code grokbot.routine.webhook-secret} (falling back to the trigger expression).
 *
 * <p>Idempotency: an explicit {@code idempotencyKey} in the payload wins; otherwise the key is a
 * stable hash of routine id + UTC day bucket + payload, so a webhook retry within the same day never
 * runs the routine twice.
 */
@Component
public class WebhookTriggerService {

    private static final Logger log = LoggerFactory.getLogger(WebhookTriggerService.class);
    private static final DateTimeFormatter BUCKET_FORMAT = DateTimeFormatter.ofPattern("yyyy-MM-dd");

    private final RoutineRepository routineRepository;
    private final RoutineRunner routineRunner;
    private final AutoBotProperties properties;
    private final Optional<Clock> clock;

    public WebhookTriggerService(RoutineRepository routineRepository, RoutineRunner routineRunner,
            AutoBotProperties properties, Optional<Clock> clock) {
        this.routineRepository = routineRepository;
        this.routineRunner = routineRunner;
        this.properties = properties;
        this.clock = clock;
    }

    /** @return the task id created for this webhook trigger */
    public Mono<String> trigger(String routineId, String token, Map<String, Object> payload) {
        return Mono.defer(() -> {
            if (routineId == null || routineId.isBlank()) {
                return Mono.error(new InvalidRequestException("routineId is required"));
            }
            Map<String, Object> body = payload == null ? Map.of() : payload;
            return routineRepository.findById(routineId)
                    .switchIfEmpty(Mono.error(new NotFoundException("routine", routineId)))
                    .flatMap(routine -> {
                        if (routine.triggerType() != TriggerType.WEBHOOK) {
                            return Mono.error(new ConflictException("routine " + routineId
                                    + " is not webhook triggered (type=" + routine.triggerType() + ")"));
                        }
                        if (!verify(routine, token)) {
                            return Mono.error(new PolicyDeniedException(
                                    "invalid webhook token for routine " + routineId));
                        }
                        String idempotencyKey = idempotencyKey(routine, body);
                        log.debug("Dispatching webhook routine {} with key {}", routineId, idempotencyKey);
                        return routineRunner.run(routine, "WEBHOOK", idempotencyKey);
                    });
        });
    }

    /** Verify a candidate token. Never throws, returns false for a missing/blank token. */
    public boolean verify(RoutineDefinition routine, String token) {
        if (routine == null || token == null || token.isBlank()) {
            return false;
        }
        String expected = routine.triggerExpression();
        if (expected != null && !expected.isBlank()
                && RoutineDigests.constantTimeEquals(token, expected.strip())) {
            return true;
        }
        String secret = resolveSecret(routine);
        if (secret == null || secret.isBlank()) {
            return false;
        }
        String hmacToken = routine.routineId() + "."
                + RoutineDigests.hmacSha256Hex(secret, routine.routineId());
        return RoutineDigests.constantTimeEquals(token, hmacToken);
    }

    /** Token a caller has to present for this routine. */
    public String issueToken(RoutineDefinition routine) {
        if (routine == null) {
            return "";
        }
        if (routine.triggerExpression() != null && !routine.triggerExpression().isBlank()) {
            return routine.triggerExpression().strip();
        }
        String secret = resolveSecret(routine);
        if (secret == null || secret.isBlank()) {
            return "";
        }
        return routine.routineId() + "." + RoutineDigests.hmacSha256Hex(secret, routine.routineId());
    }

    /** Stable idempotency key for a webhook delivery. */
    public String idempotencyKey(RoutineDefinition routine, Map<String, Object> payload) {
        Map<String, Object> body = payload == null ? Map.of() : payload;
        Object explicit = body.get("idempotencyKey");
        if (explicit instanceof String key && !key.isBlank()) {
            return "webhook:" + routine.routineId() + ":" + key.strip();
        }
        Instant now = Instant.now(clock.orElse(Clock.systemUTC()));
        String bucket = ZonedDateTime.ofInstant(now, ZoneOffset.UTC).format(BUCKET_FORMAT);
        String payloadHash = RoutineDigests.sha256Hex(JsonUtils.write(new TreeMap<>(body)));
        return "webhook:" + routine.routineId() + ":" + bucket + ":" + payloadHash;
    }

    private String resolveSecret(RoutineDefinition routine) {
        String configured = properties.getRoutine().getWebhookSecret();
        if (configured != null && !configured.isBlank()) {
            return configured;
        }
        Object fromPolicy = routine.approvalPolicy().get("webhookSecret");
        if (fromPolicy instanceof String value && !value.isBlank()) {
            return value;
        }
        String expression = routine.triggerExpression();
        return expression == null || expression.isBlank() ? "" : expression.strip();
    }
}
