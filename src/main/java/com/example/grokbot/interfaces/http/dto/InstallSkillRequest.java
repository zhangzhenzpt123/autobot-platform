package com.example.grokbot.interfaces.http.dto;

/** Request to install a third-party skill from Markdown + YAML front matter. */
public record InstallSkillRequest(String markdown) {
}
