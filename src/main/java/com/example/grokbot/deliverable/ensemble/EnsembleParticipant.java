package com.example.grokbot.deliverable.ensemble;

import java.time.Instant;

/** One bot taking part in a multi-bot (ensemble) run. */
public record EnsembleParticipant(
        String botId,
        String botName,
        String format,
        String taskId,
        String status,
        String artifactId,
        String artifactName,
        String summary,
        String error,
        Instant startedAt,
        Instant finishedAt) {

    public EnsembleParticipant {
        status = status == null ? "QUEUED" : status;
    }

    public EnsembleParticipant running(String newTaskId, Instant now) {
        return new EnsembleParticipant(botId, botName, format, newTaskId, "RUNNING",
                artifactId, artifactName, summary, error, now, null);
    }

    public EnsembleParticipant completed(String newStatus, String newArtifactId,
            String newArtifactName, String newSummary, String newError, Instant now) {
        return new EnsembleParticipant(botId, botName, format, taskId, newStatus,
                newArtifactId, newArtifactName, newSummary, newError, startedAt, now);
    }

    public boolean succeeded() {
        return "SUCCEEDED".equals(status);
    }
}
