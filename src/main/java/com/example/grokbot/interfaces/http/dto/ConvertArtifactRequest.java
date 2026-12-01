package com.example.grokbot.interfaces.http.dto;

/** Convert an existing artifact to another deliverable format. */
public record ConvertArtifactRequest(String targetFormat, String title) {
}
