package com.example.grokbot.deliverable.bot;

import com.example.grokbot.bot.BotService;
import com.example.grokbot.bot.domain.BotProfile;
import com.example.grokbot.common.util.Texts;
import com.example.grokbot.deliverable.BuiltinBotCatalog;
import com.example.grokbot.deliverable.BuiltinBotService;
import com.example.grokbot.deliverable.BuiltinBotSpec;
import com.example.grokbot.deliverable.DeliverableFormat;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

/** Creates and resolves the built-in deliverable bots for each tenant. */
@Service
public class DefaultBuiltinBotService implements BuiltinBotService {

    private static final Logger log = LoggerFactory.getLogger(DefaultBuiltinBotService.class);

    private final BotService botService;
    private final BuiltinBotCatalog catalog;
    private final Map<String, Mono<List<BotProfile>>> inFlight = new ConcurrentHashMap<>();

    public DefaultBuiltinBotService(BotService botService, BuiltinBotCatalog catalog) {
        this.botService = botService;
        this.catalog = catalog;
    }

    @Override
    public List<BuiltinBotSpec> specs() {
        return catalog.ordered();
    }

    @Override
    public Flux<BotProfile> ensureBuiltins(String userId) {
        if (Texts.isBlank(userId)) {
            return Flux.error(new com.example.grokbot.common.error.InvalidRequestException(
                    "userId is required to ensure built-in bots"));
        }
        Mono<List<BotProfile>> created = Mono.defer(() -> doEnsure(userId)).cache();
        Mono<List<BotProfile>> existing = inFlight.putIfAbsent(userId, created);
        Mono<List<BotProfile>> effective = existing == null ? created : existing;
        return effective.flatMapMany(Flux::fromIterable)
                .doFinally(signal -> inFlight.remove(userId, created));
    }

    private Mono<List<BotProfile>> doEnsure(String userId) {
        return botService.list(userId, 200, 0)
                .flatMap(existing -> {
                    Map<String, BotProfile> byFormat = new LinkedHashMap<>();
                    for (BotProfile bot : existing) {
                        Object format = bot.config().get("builtinFormat");
                        if (format instanceof String value && !byFormat.containsKey(value)) {
                            byFormat.put(value, bot);
                        }
                    }
                    List<BuiltinBotSpec> missing = catalog.ordered().stream()
                            .filter(spec -> !byFormat.containsKey(spec.format().id()))
                            .toList();
                    Mono<List<BotProfile>> created = Flux.fromIterable(missing)
                            .concatMap(spec -> botService.create(userId, spec.toCommand())
                                    .doOnNext(bot -> log.info(
                                            "Seeded built-in deliverable bot '{}' ({}) for user {}",
                                            bot.name(), spec.format().id(), userId)))
                            .collectList();
                    return created.map(createdBots -> {
                        List<BotProfile> all = new ArrayList<>(existing);
                        all.addAll(createdBots);
                        return all.stream()
                                .filter(bot -> bot.config().get("builtinFormat") != null)
                                .sorted(Comparator.comparingInt(bot -> builtinOrder(bot)))
                                .toList();
                    });
                });
    }

    private int builtinOrder(BotProfile bot) {
        Object order = bot.config().get("builtinOrder");
        if (order instanceof Number number) {
            return number.intValue();
        }
        for (BuiltinBotSpec spec : catalog.ordered()) {
            if (spec.format().id().equals(String.valueOf(bot.config().get("builtinFormat")))) {
                return spec.format().ordinal();
            }
        }
        return Integer.MAX_VALUE;
    }

    @Override
    public Mono<Optional<DeliverableFormat>> formatForBot(String userId, String botId) {
        if (Texts.isBlank(botId)) {
            return Mono.just(Optional.empty());
        }
        return botService.get(userId, botId)
                .map(bot -> {
                    Object value = bot.config().get("builtinFormat");
                    if (value == null) {
                        value = bot.config().get("deliverableFormat");
                    }
                    return Optional.ofNullable(DeliverableFormat.fromNullable(
                            value == null ? null : String.valueOf(value)));
                })
                .defaultIfEmpty(Optional.empty())
                .onErrorResume(error -> Mono.just(Optional.empty()));
    }
}
