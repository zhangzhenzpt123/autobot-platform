package com.example.grokbot.interfaces.http.dto;

/** Text content edit for an artifact; the platform stores it as a new version. */
public record UpdateArtifactContentRequest(String content, String note) {
}
