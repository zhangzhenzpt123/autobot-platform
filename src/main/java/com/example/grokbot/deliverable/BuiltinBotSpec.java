package com.example.grokbot.deliverable;

import com.example.grokbot.bot.domain.CreateBotCommand;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Declarative definition of one built-in deliverable bot. */
public record BuiltinBotSpec(
        DeliverableFormat format,
        String name,
        String role,
        String description,
        String systemPrompt,
        String samplePrompt,
        List<String> skillIds,
        Map<String, Object> config) {

    public BuiltinBotSpec {
        skillIds = skillIds == null ? List.of() : List.copyOf(skillIds);
        config = config == null ? Map.of() : Map.copyOf(config);
    }

    /** Conversion to the regular bot creation command (keeps the builtin marker in config). */
    public CreateBotCommand toCommand() {
        Map<String, Object> merged = new LinkedHashMap<>(config);
        merged.put("builtin", true);
        merged.put("builtinFormat", format.id());
        merged.put("builtinOrder", format.ordinal());
        merged.put("deliverableFormat", format.id());
        return new CreateBotCommand(name, role, description, systemPrompt, null, skillIds, List.of(),
                merged);
    }
}
