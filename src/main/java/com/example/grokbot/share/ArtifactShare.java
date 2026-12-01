package com.example.grokbot.share;

import java.time.Instant;

/** A public share link for one artifact (local token URL or S3 public URL). */
public record ArtifactShare(
        String token,
        String artifactId,
        String userId,
        String mode,
        String url,
        Instant createdAt) {
}
