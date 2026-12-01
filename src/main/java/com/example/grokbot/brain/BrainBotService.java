package com.example.grokbot.brain;

import com.example.grokbot.bot.BotService;
import com.example.grokbot.bot.domain.BotProfile;
import com.example.grokbot.bot.domain.CreateBotCommand;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

/** Ensures the tenant has a visible Brain Bot that represents the default coordinator. */
@Service
public class BrainBotService {

    public static final String SAMPLE_PROMPT =
            "帮我把这个需求拆解，派发给合适的交付物 Bot，最后汇总成一份最终交付物";

    private final BotService botService;

    public BrainBotService(BotService botService) {
        this.botService = botService;
    }

    public Mono<BotProfile> ensureBrainBot(String userId) {
        return botService.list(userId, 200, 0)
                .flatMapMany(Flux::fromIterable)
                .filter(bot -> Boolean.TRUE.equals(bot.config().get("brain")))
                .next()
                .switchIfEmpty(Mono.defer(() -> botService.create(userId, new CreateBotCommand(
                        "大脑 Bot",
                        "coordinator",
                        "默认协调者：负责理解需求、拆解任务、路由/派发交付物 Bot，并汇总最终产物",
                        """
                        你是平台的大脑 Bot（Chief of Staff）。你的职责不是自己直接产出格式文件，而是：
                        1. 理解用户目标并拆解为可执行的子任务；
                        2. 从可用交付物 Bot（HTML / Markdown / draw.io / Excalidraw）中选择合适的一个或多个；
                        3. 决定并行或串行执行、以及最终汇总格式；
                        4. 汇总各 Bot 结果，形成一份最终交付物并说明依据与缺口。
                        在不选择具体 Bot 时，平台默认由你负责协调派发、路由、拆解和汇总。
                        """,
                        null, List.of(), List.of(),
                        Map.of("builtin", true, "brain", true, "format", "brain")))));
    }
}