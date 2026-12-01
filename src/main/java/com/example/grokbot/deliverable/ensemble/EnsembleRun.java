package com.example.grokbot.deliverable.ensemble;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

/** Durable state of a multi-bot collaboration run (parallel or serial) and its final artifact. */
public record EnsembleRun(
        String ensembleId,
        String userId,
        String prompt,
        String title,
        String mode,
        String aggregationFormat,
        String status,
        List<EnsembleParticipant> participants,
        String finalArtifactId,
        String finalFileName,
        String finalMimeType,
        long finalSizeBytes,
        String summary,
        String error,
        Instant createdAt,
        Instant updatedAt,
        Instant finishedAt) {

    public EnsembleRun {
        participants = participants == null ? List.of() : List.copyOf(participants);
        mode = mode == null ? "parallel" : mode;
        status = status == null ? "RUNNING" : status;
    }

    public EnsembleRun withParticipants(List<EnsembleParticipant> newParticipants) {
        return new EnsembleRun(ensembleId, userId, prompt, title, mode, aggregationFormat, status,
                newParticipants, finalArtifactId, finalFileName, finalMimeType, finalSizeBytes,
                summary, error, createdAt, Instant.now(), finishedAt);
    }

    public EnsembleRun withParticipant(EnsembleParticipant updated) {
        List<EnsembleParticipant> copy = new ArrayList<>(participants);
        for (int i = 0; i < copy.size(); i++) {
            EnsembleParticipant current = copy.get(i);
            if (current.botId().equals(updated.botId())
                    && (current.taskId() == null || current.taskId().equals(updated.taskId()))) {
                copy.set(i, updated);
                return withParticipants(copy);
            }
        }
        copy.add(updated);
        return withParticipants(copy);
    }

    public EnsembleRun succeeded(String newArtifactId, String newFileName, String newMimeType,
            long newSizeBytes, String newSummary, Instant now) {
        return new EnsembleRun(ensembleId, userId, prompt, title, mode, aggregationFormat,
                "SUCCEEDED", participants, newArtifactId, newFileName, newMimeType, newSizeBytes,
                newSummary, null, createdAt, now, now);
    }

    public EnsembleRun failed(String newError, Instant now) {
        return new EnsembleRun(ensembleId, userId, prompt, title, mode, aggregationFormat,
                "FAILED", participants, finalArtifactId, finalFileName, finalMimeType,
                finalSizeBytes, summary, newError, createdAt, now, now);
    }

    public boolean finished() {
        return "SUCCEEDED".equals(status) || "FAILED".equals(status)
                || "CANCELLED".equals(status);
    }
}
