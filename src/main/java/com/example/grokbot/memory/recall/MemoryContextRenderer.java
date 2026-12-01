package com.example.grokbot.memory.recall;

import com.example.grokbot.common.enums.MemoryLayer;
import com.example.grokbot.memory.domain.AgentMemory;
import com.example.grokbot.memory.domain.MemoryLifecycle;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Renders recalled memories into the compact "Long-term memory" prompt block. Every item carries a
 * label so the model can tell preferences, episodes and project context apart and judge how
 * trustworthy/important each item is. Source, age, confidence and memory id are appended after the
 * content so prompt-cache stable prefixes stay unchanged.
 */
public final class MemoryContextRenderer {

    public static final String HEADER = "## Long-term memory";

    public String render(List<AgentMemory> memories) {
        if (memories == null || memories.isEmpty()) {
            return "";
        }
        StringBuilder block = new StringBuilder(HEADER).append('\n');
        for (AgentMemory memory : memories) {
            block.append(renderItem(memory)).append('\n');
        }
        return block.toString().stripTrailing();
    }

    public String renderItem(AgentMemory memory) {
        if (memory == null) {
            return "";
        }
        StringBuilder line = new StringBuilder();
        line.append("- [").append(memory.type()).append("|").append(layerTag(memory.layer()))
                .append("|importance=")
                .append(String.format(Locale.ROOT, "%.2f", memory.importance())).append("] ")
                .append(oneLine(memory.content()));
        List<String> extras = new ArrayList<>();
        Map<String, Object> metadata = memory.metadata();
        if (MemoryLifecycle.isPinned(memory)) {
            extras.add("pinned");
        }
        Object source = metadata.get("source");
        if (source != null && !String.valueOf(source).isBlank()) {
            extras.add("source=" + String.valueOf(source));
        }
        double confidence = MemoryLifecycle.confidence(memory, 0.0);
        if (confidence > 0) {
            extras.add("confidence=" + String.format(Locale.ROOT, "%.2f", confidence));
        }
        String age = age(memory);
        if (!age.isBlank()) {
            extras.add("age=" + age);
        }
        if (memory.memoryId() != null && !memory.memoryId().isBlank()) {
            extras.add("id=" + memory.memoryId());
        }
        if (!extras.isEmpty()) {
            line.append(" (").append(String.join(", ", extras)).append(')');
        }
        if (confidence > 0 && confidence < 0.5) {
            line.append(" [low confidence, reference only]");
        }
        return line.toString();
    }

    public static String layerTag(MemoryLayer layer) {
        if (layer == null) {
            return "L3";
        }
        return switch (layer) {
            case WORKING -> "L1";
            case EPISODIC -> "L2";
            case SEMANTIC -> "L3";
            case ARTIFACT -> "L4";
        };
    }

    private static String age(AgentMemory memory) {
        Instant timestamp = MemoryLifecycle.instantValue(
                memory.metadata().get(MemoryLifecycle.LAST_CONFIRMED_AT));
        if (timestamp == null) {
            timestamp = memory.createdAt() != null ? memory.createdAt() : memory.updatedAt();
        }
        if (timestamp == null) {
            return "";
        }
        Duration duration = Duration.between(timestamp, Instant.now());
        if (duration.isNegative()) {
            return "just now";
        }
        long minutes = duration.toMinutes();
        if (minutes < 60) {
            return Math.max(1, minutes) + "m";
        }
        long hours = duration.toHours();
        if (hours < 48) {
            return hours + "h";
        }
        return duration.toDays() + "d";
    }

    private static String oneLine(String content) {
        if (content == null) {
            return "";
        }
        return content.replaceAll("\\s+", " ").strip();
    }
}
