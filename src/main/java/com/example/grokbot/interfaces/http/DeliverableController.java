package com.example.grokbot.interfaces.http;

import com.example.grokbot.bot.domain.BotProfile;
import com.example.grokbot.brain.BrainBotService;
import com.example.grokbot.common.security.TenantContext;
import com.example.grokbot.common.util.PageResult;
import com.example.grokbot.deliverable.BuiltinBotService;
import com.example.grokbot.deliverable.BuiltinBotSpec;
import com.example.grokbot.deliverable.DeliverableFormat;
import com.example.grokbot.deliverable.DeliverableFormatDescriptor;
import com.example.grokbot.deliverable.DeliverableRequest;
import com.example.grokbot.deliverable.DeliverableResult;
import com.example.grokbot.deliverable.DeliverableService;
import com.example.grokbot.deliverable.routing.BotRouteResult;
import com.example.grokbot.deliverable.routing.BotRouter;
import com.example.grokbot.interfaces.http.dto.BuiltinBotView;
import com.example.grokbot.interfaces.http.dto.CreateDeliverableRequest;
import com.example.grokbot.interfaces.http.dto.RouteBotRequest;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Mono;

/** Built-in deliverable bots and direct deliverable generation API. */
@RestController
@RequestMapping("/v1")
public class DeliverableController {

    private final BuiltinBotService builtinBotService;
    private final DeliverableService deliverableService;
    private final BotRouter botRouter;
    private final BrainBotService brainBotService;

    public DeliverableController(BuiltinBotService builtinBotService,
            DeliverableService deliverableService, BotRouter botRouter,
            BrainBotService brainBotService) {
        this.builtinBotService = builtinBotService;
        this.deliverableService = deliverableService;
        this.botRouter = botRouter;
        this.brainBotService = brainBotService;
    }

    /**
     * The tenant's built-in bots (created lazily on first access): four deliverable bots plus the
     * Brain Bot coordinator (shown first, used by default when no specific bot is selected).
     */
    @GetMapping("/builtin-bots")
    public Mono<PageResult<BuiltinBotView>> builtinBots() {
        return TenantContext.userId().flatMap(userId -> builtinBotService.ensureBuiltins(userId)
                .map(bot -> toView(bot, specFor(bot)))
                .collectList()
                .flatMap(deliverableBots -> brainBotService.ensureBrainBot(userId)
                        .map(brainBot -> {
                            List<BuiltinBotView> all = new ArrayList<>();
                            all.add(toBrainView(brainBot));
                            all.addAll(deliverableBots);
                            return PageResult.of(all);
                        })));
    }

    /** Supported formats plus the built-in bot that produces each one. */
    @GetMapping("/deliverables/formats")
    public Mono<PageResult<DeliverableFormatDescriptor>> formats() {
        return TenantContext.userId()
                .flatMap(userId -> deliverableService.formats(userId).map(PageResult::of));
    }

    /**
     * Analyze the prompt and choose the most suitable built-in deliverable bot. Used by the web
     * console when no specific bot is selected (explicit format/bot always win).
     */
    @PostMapping("/bots/route")
    public Mono<BotRouteResult> route(@RequestBody RouteBotRequest request) {
        if (request.prompt() == null || request.prompt().isBlank()) {
            return Mono.error(new com.example.grokbot.common.error.InvalidRequestException(
                    "prompt is required for bot routing"));
        }
        return TenantContext.userId().flatMap(userId -> botRouter.route(userId,
                request.prompt(), request.format(), request.botId()));
    }

    /** Generate a deliverable immediately (HTML / Markdown / draw.io / Excalidraw). */
    @PostMapping("/deliverables")
    public Mono<DeliverableResult> generate(@RequestBody CreateDeliverableRequest request) {
        DeliverableFormat format = DeliverableFormat.fromNullable(request.format());
        Map<String, Object> metadata = request.metadata() == null ? Map.of() : request.metadata();
        return TenantContext.userId().flatMap(userId -> deliverableService.generate(
                new DeliverableRequest(userId, request.botId(), null, format, request.title(),
                        request.prompt(), request.content(), metadata)));
    }

    private BuiltinBotView toBrainView(BotProfile bot) {
        return new BuiltinBotView(bot.botId(), bot.name(), bot.role(), bot.description(),
                "brain", "大脑 / 协调", "—", "text/markdown",
                BrainBotService.SAMPLE_PROMPT, List.of());
    }

    private BuiltinBotView toView(BotProfile bot, Optional<BuiltinBotSpec> spec) {
        String formatId = String.valueOf(bot.config().getOrDefault("builtinFormat", "markdown"));
        DeliverableFormat format = DeliverableFormat.fromNullable(formatId);
        DeliverableFormat effective = format == null ? DeliverableFormat.MARKDOWN : format;
        return new BuiltinBotView(bot.botId(), bot.name(), bot.role(), bot.description(),
                effective.id(), effective.label(), effective.extension(), effective.mimeType(),
                spec.map(BuiltinBotSpec::samplePrompt).orElse(""),
                bot.skillIds());
    }

    private Optional<BuiltinBotSpec> specFor(BotProfile bot) {
        String formatId = String.valueOf(bot.config().get("builtinFormat"));
        List<BuiltinBotSpec> specs = builtinBotService.specs();
        return specs.stream().filter(spec -> spec.format().id().equals(formatId)).findFirst();
    }
}