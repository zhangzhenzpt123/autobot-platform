package com.example.grokbot.deliverable.routing;

import java.util.List;

/** Result of automatic bot routing based on the user's request. */
public record BotRouteResult(
        String botId,
        String botName,
        String format,
        String formatLabel,
        double confidence,
        String reason,
        List<String> signals,
        boolean usedModel) {

    public BotRouteResult {
        signals = signals == null ? List.of() : List.copyOf(signals);
    }
}
