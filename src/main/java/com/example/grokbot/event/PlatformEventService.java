package com.example.grokbot.event;

import com.example.grokbot.event.domain.PlatformEvent;
import com.example.grokbot.common.enums.PlatformEventType;
import java.util.Map;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

/** Publishes events (persist + fan-out) and streams task events with Last-Event-ID replay. */
public interface PlatformEventService {

    Mono<PlatformEvent> publish(PlatformEvent event);

    Mono<PlatformEvent> emit(String userId, String botId, String taskId, String runId, String agentId,
            String parentAgentId, PlatformEventType type, Map<String, Object> payload);

    /** History then live events, ordered and de-duplicated by sequence. */
    Flux<PlatformEvent> streamTask(String taskId, String lastEventId);

    Flux<PlatformEvent> streamUser(String userId, String lastEventId);
}
