package com.example.grokbot.brain;

import java.time.Instant;

/** Durable state of one Brain Bot coordination run. */
public record BrainRun(
        String brainRunId,
        String userId,
        String prompt,
        String title,
        String status,
        String ensembleId,
        BrainPlan plan,
        String finalArtifactId,
        String finalFileName,
        String finalMimeType,
        long finalSizeBytes,
        String summary,
        String error,
        Instant createdAt,
        Instant updatedAt,
        Instant finishedAt) {

    public BrainRun {
        status = status == null ? "RUNNING" : status;
    }

    public BrainRun withEnsemble(String newEnsembleId, Instant now) {
        return new BrainRun(brainRunId, userId, prompt, title, status, newEnsembleId, plan,
                finalArtifactId, finalFileName, finalMimeType, finalSizeBytes, summary, error,
                createdAt, now, finishedAt);
    }

    public BrainRun synced(String newStatus, String newEnsembleId, String newArtifactId,
            String newFileName, String newMimeType, long newSizeBytes, String newSummary,
            String newError, Instant now) {
        boolean finished = "SUCCEEDED".equals(newStatus) || "FAILED".equals(newStatus)
                || "CANCELLED".equals(newStatus);
        return new BrainRun(brainRunId, userId, prompt, title, newStatus, newEnsembleId, plan,
                newArtifactId, newFileName, newMimeType, newSizeBytes, newSummary, newError,
                createdAt, now, finished ? now : finishedAt);
    }
}
