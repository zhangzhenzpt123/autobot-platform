package com.example.grokbot.artifact.ai;

import java.time.Instant;

/** One AI-driven edit of a deliverable artifact. */
public record AiEditRun(
        String editId,
        String userId,
        String artifactId,
        String taskId,
        String instruction,
        String status,
        int baseVersion,
        int newVersion,
        String fileName,
        String mimeType,
        String taskSummary,
        String error,
        Instant createdAt,
        Instant updatedAt,
        Instant finishedAt) {

    public AiEditRun withTask(String newTaskId, Instant now) {
        return new AiEditRun(editId, userId, artifactId, newTaskId, instruction, status,
                baseVersion, newVersion, fileName, mimeType, taskSummary, error,
                createdAt, now, finishedAt);
    }

    public AiEditRun succeeded(int version, String newFileName, String newMimeType,
            String summary, Instant now) {
        return new AiEditRun(editId, userId, artifactId, taskId, instruction, "SUCCEEDED",
                baseVersion, version, newFileName, newMimeType, summary, null,
                createdAt, now, now);
    }

    public AiEditRun failed(String newError, Instant now) {
        return new AiEditRun(editId, userId, artifactId, taskId, instruction, "FAILED",
                baseVersion, newVersion, fileName, mimeType, taskSummary, newError,
                createdAt, now, now);
    }
}
