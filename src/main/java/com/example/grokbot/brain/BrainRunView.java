package com.example.grokbot.brain;

import com.example.grokbot.deliverable.ensemble.EnsembleParticipant;
import java.time.Instant;
import java.util.List;

/** API view of a Brain Bot run: plan + delegated participant progress + final artifact. */
public record BrainRunView(
        String brainRunId,
        String userId,
        String prompt,
        String title,
        String status,
        String mode,
        BrainPlan plan,
        String ensembleId,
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

    public BrainRunView {
        participants = participants == null ? List.of() : List.copyOf(participants);
    }
}
