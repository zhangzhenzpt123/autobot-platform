package com.example.grokbot.brain;

/** One decomposed subtask in a brain plan. */
public record BrainStep(String title, String botFormat, String goal) {
}
