package com.example.grokbot.routine;

import com.example.grokbot.common.enums.TriggerType;
import com.example.grokbot.routine.domain.RoutineDefinition;
import com.example.grokbot.routine.domain.RoutineRun;
import java.util.List;
import java.util.Map;
import reactor.core.publisher.Mono;

/** Application service for routines (CRUD + manual/webhook trigger). */
public interface RoutineService {

    Mono<RoutineDefinition> create(String userId, CreateRoutineCommand command);

    Mono<RoutineDefinition> update(String userId, String routineId, RoutineDefinition patch);

    Mono<RoutineDefinition> get(String userId, String routineId);

    Mono<List<RoutineDefinition>> list(String userId, int limit, int offset);

    Mono<RoutineDefinition> pause(String userId, String routineId);

    Mono<RoutineDefinition> resume(String userId, String routineId);

    Mono<Void> delete(String userId, String routineId);

    Mono<RoutineRun> trigger(String userId, String routineId);

    Mono<RoutineRun> triggerWebhook(String routineId, String token, Map<String, Object> payload);

    Mono<List<RoutineRun>> runs(String userId, String routineId, int limit);

    record CreateRoutineCommand(
            String name,
            String botId,
            String skillId,
            TriggerType triggerType,
            String triggerExpression,
            String timezone,
            Map<String, Object> input,
            boolean enabled,
            Map<String, Object> approvalPolicy) {
        public CreateRoutineCommand {
            input = input == null ? Map.of() : Map.copyOf(input);
            approvalPolicy = approvalPolicy == null ? Map.of() : Map.copyOf(approvalPolicy);
        }
    }
}
