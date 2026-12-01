package com.example.grokbot.interfaces.http;

import com.example.grokbot.bot.BotService;
import com.example.grokbot.bot.domain.BotProfile;
import com.example.grokbot.common.security.TenantContext;
import com.example.grokbot.common.util.PageResult;
import com.example.grokbot.interfaces.http.dto.CreateBotRequest;
import com.example.grokbot.interfaces.http.dto.UpdateBotRequest;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Mono;

/** Bot management API. */
@RestController
@RequestMapping("/v1/bots")
public class BotController {

    private final BotService botService;

    public BotController(BotService botService) {
        this.botService = botService;
    }

    @PostMapping
    public Mono<BotProfile> create(@RequestBody CreateBotRequest request) {
        return TenantContext.userId().flatMap(userId -> botService.create(userId, request.toCommand()));
    }

    @GetMapping
    public Mono<PageResult<BotProfile>> list(@RequestParam(defaultValue = "50") int limit,
            @RequestParam(defaultValue = "0") int offset) {
        return TenantContext.userId()
                .flatMap(userId -> botService.list(userId, limit, offset)
                        .map(PageResult::of));
    }

    @GetMapping("/{botId}")
    public Mono<BotProfile> get(@PathVariable String botId) {
        return TenantContext.userId().flatMap(userId -> botService.get(userId, botId));
    }

    @PatchMapping("/{botId}")
    public Mono<BotProfile> update(@PathVariable String botId, @RequestBody UpdateBotRequest request) {
        return TenantContext.userId()
                .flatMap(userId -> botService.update(userId, botId, request.patch()));
    }

    @DeleteMapping("/{botId}")
    public Mono<BotProfile> archive(@PathVariable String botId) {
        return TenantContext.userId().flatMap(userId -> botService.archive(userId, botId));
    }
}
