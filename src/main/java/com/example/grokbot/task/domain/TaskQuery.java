package com.example.grokbot.task.domain;

import com.example.grokbot.common.enums.TaskStatus;

/** Filter for task listing. */
public record TaskQuery(
        String userId,
        String botId,
        String parentTaskId,
        TaskStatus status,
        int limit,
        int offset) {

    public TaskQuery {
        limit = limit <= 0 ? 50 : Math.min(limit, 200);
        offset = Math.max(0, offset);
    }

    public static TaskQuery byUser(String userId) {
        return new TaskQuery(userId, null, null, null, 50, 0);
    }
}
