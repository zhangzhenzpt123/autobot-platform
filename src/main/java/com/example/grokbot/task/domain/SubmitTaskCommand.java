package com.example.grokbot.task.domain;

import com.example.grokbot.common.enums.TaskPriority;
import java.util.Map;

/** Command accepted by the task runtime. Idempotency key prevents duplicate side effects. */
public record SubmitTaskCommand(
        String userId,
        String botId,
        String conversationId,
        String parentTaskId,
        String goal,
        TaskPriority priority,
        String framework,
        String idempotencyKey,
        Map<String, Object> context) {

    public SubmitTaskCommand {
        priority = priority == null ? TaskPriority.NORMAL : priority;
        context = context == null ? Map.of() : Map.copyOf(context);
    }
}
