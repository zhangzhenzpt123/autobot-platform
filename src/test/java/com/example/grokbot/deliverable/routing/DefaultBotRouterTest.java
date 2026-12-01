package com.example.grokbot.deliverable.routing;

import static org.assertj.core.api.Assertions.assertThat;

import com.example.grokbot.agent.runtime.LlmGateway;
import com.example.grokbot.bot.domain.BotProfile;
import com.example.grokbot.common.enums.BotStatus;
import com.example.grokbot.deliverable.BuiltinBotService;
import com.example.grokbot.deliverable.BuiltinBotSpec;
import com.example.grokbot.deliverable.DeliverableFormat;
import java.time.Instant;
import java.util.Arrays;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;

class DefaultBotRouterTest {

    private final List<BotProfile> bots = Arrays.stream(DeliverableFormat.values())
            .map(format -> new BotProfile("bot-" + format.id(), "u1",
                    "Bot " + format.label(), "deliverable", format.description(), "", null,
                    BotStatus.ACTIVE, List.of(), List.of(),
                    Map.of("builtinFormat", format.id()), Instant.now(), Instant.now()))
            .toList();

    private final BuiltinBotService builtinBotService = new BuiltinBotService() {
        @Override
        public Flux<BotProfile> ensureBuiltins(String userId) {
            return Flux.fromIterable(bots);
        }

        @Override
        public Mono<Optional<DeliverableFormat>> formatForBot(String userId, String botId) {
            return Mono.just(bots.stream()
                    .filter(bot -> bot.botId().equals(botId))
                    .map(bot -> DeliverableFormat.from(String.valueOf(
                            bot.config().get("builtinFormat"))))
                    .findFirst());
        }

        @Override
        public List<BuiltinBotSpec> specs() {
            return List.of();
        }
    };

    private DefaultBotRouter router(LlmGateway gateway) {
        ObjectProvider<LlmGateway> provider = new ObjectProvider<>() {
            @Override
            public LlmGateway getObject() {
                return gateway;
            }

            @Override
            public LlmGateway getObject(Object... args) {
                return gateway;
            }

            @Override
            public LlmGateway getIfAvailable() {
                return gateway;
            }

            @Override
            public Iterator<LlmGateway> iterator() {
                return gateway == null ? List.<LlmGateway>of().iterator()
                        : List.of(gateway).iterator();
            }
        };
        return new DefaultBotRouter(builtinBotService, provider);
    }

    private BotRouteResult route(String prompt) {
        return router(null).route("u1", prompt, null, null).block();
    }

    @Test
    void routesHtmlByKeywords() {
        BotRouteResult result = route("生成一个官网落地页，做成 HTML 页面，包含产品亮点");
        assertThat(result.format()).isEqualTo("html");
        assertThat(result.botId()).isEqualTo("bot-html");
        assertThat(result.confidence()).isGreaterThan(0.8);
        assertThat(result.signals()).isNotEmpty();
        assertThat(result.usedModel()).isFalse();
    }

    @Test
    void routesMarkdownByKeywords() {
        BotRouteResult result = route("整理一份季度复盘报告，输出 markdown 文档");
        assertThat(result.format()).isEqualTo("markdown");
        assertThat(result.botId()).isEqualTo("bot-markdown");
    }

    @Test
    void routesMindMapByKeywords() {
        BotRouteResult result = route("用思维导图拆解 AI 客服产品的市场、方案、架构与风险");
        assertThat(result.format()).isEqualTo("mindmap");
        assertThat(result.botId()).isEqualTo("bot-mindmap");
        assertThat(route("把这份季度复盘整理成一张脑图").format()).isEqualTo("mindmap");
        assertThat(route("用 XMind 画一个产品规划思维导图").format()).isEqualTo("mindmap");
    }

    @Test
    void routesArchitectureByKeywords() {
        BotRouteResult result = route("画一个微服务系统架构图，包含网关、服务与数据库");
        assertThat(result.format()).isEqualTo("architecture");
        assertThat(result.botId()).isEqualTo("bot-architecture");
        assertThat(route("设计一个云原生系统架构，包含接入层、服务层与数据层")
                .format()).isEqualTo("architecture");
        assertThat(route("用 C4 模型画一张系统架构蓝图").format()).isEqualTo("architecture");
    }

    @Test
    void routesAnyDrawioDiagramType() {
        assertThat(route("用 draw.io 画一个 BPMN 请假审批流程，包含审批网关与驳回分支")
                .format()).isEqualTo("drawio");
        assertThat(route("画一个 UML 类图，包含 User、Order 与 Product 的关系")
                .format()).isEqualTo("drawio");
        assertThat(route("用 draw.io 画一个 ER 图，包含用户、订单、商品和支付记录")
                .format()).isEqualTo("drawio");
        assertThat(route("画一个公司组织架构图，包含 CEO、部门与团队")
                .format()).isEqualTo("drawio");
    }

    @Test
    void routesPptxByKeywords() {
        BotRouteResult result = route("做一个产品路演 PowerPoint 演示文稿，包含 10 页幻灯片");
        assertThat(result.format()).isEqualTo("pptx");
        assertThat(result.botId()).isEqualTo("bot-pptx");
        assertThat(result.confidence()).isGreaterThan(0.8);
    }

    @Test
    void routesExcalidrawByKeywords() {
        BotRouteResult result = route("画一个手绘风格的白板草图，梳理头脑风暴流程白板");
        assertThat(result.format()).isEqualTo("excalidraw");
        assertThat(result.botId()).isEqualTo("bot-excalidraw");
    }

    @Test
    void explicitFormatWinsOverKeywords() {
        BotRouteResult result = router(null)
                .route("u1", "生成一个 HTML 页面", "drawio", null).block();
        assertThat(result.format()).isEqualTo("drawio");
        assertThat(result.confidence()).isEqualTo(1.0);
        assertThat(result.reason()).contains("用户指定格式");
    }

    @Test
    void explicitBotWinsOverKeywords() {
        BotRouteResult result = router(null)
                .route("u1", "生成 Markdown 文档", null, "bot-excalidraw").block();
        assertThat(result.format()).isEqualTo("excalidraw");
        assertThat(result.confidence()).isEqualTo(1.0);
        assertThat(result.reason()).contains("用户指定 Bot");
    }

    @Test
    void ambiguousRequestUsesModelClassification() {
        LlmGateway gateway = new LlmGateway() {
            @Override
            public Mono<LlmResponse> complete(LlmRequest request) {
                return Mono.just(new LlmResponse("", "fake", Map.of()));
            }

            @Override
            public Flux<String> stream(LlmRequest request) {
                return Flux.empty();
            }

            @Override
            public Mono<String> json(LlmRequest request) {
                return Mono.just("{\"format\":\"drawio\",\"confidence\":0.81,"
                        + "\"reason\":\"用户需要一张示意图\"}");
            }

            @Override
            public String provider() {
                return "deepseek";
            }

            @Override
            public boolean available() {
                return true;
            }
        };
        BotRouteResult result = router(gateway)
                .route("u1", "帮我准备一下周五要用的材料", null, null).block();
        assertThat(result.format()).isEqualTo("drawio");
        assertThat(result.usedModel()).isTrue();
        assertThat(result.reason()).contains("模型分析");
    }

    @Test
    void ambiguousRequestFallsBackToMarkdownWithoutModel() {
        BotRouteResult result = route("帮我准备一下周五要用的材料");
        assertThat(result.format()).isEqualTo("markdown");
        assertThat(result.confidence()).isLessThan(0.5);
        assertThat(result.usedModel()).isFalse();
    }

    @Test
    void invalidModelJsonFallsBackToHeuristic() {
        LlmGateway gateway = new LlmGateway() {
            @Override
            public Mono<LlmResponse> complete(LlmRequest request) {
                return Mono.just(new LlmResponse("", "fake", Map.of()));
            }

            @Override
            public Flux<String> stream(LlmRequest request) {
                return Flux.empty();
            }

            @Override
            public Mono<String> json(LlmRequest request) {
                return Mono.just("not-json");
            }

            @Override
            public String provider() {
                return "deepseek";
            }

            @Override
            public boolean available() {
                return true;
            }
        };
        BotRouteResult result = router(gateway)
                .route("u1", "帮我准备一下周五要用的材料", null, null).block();
        assertThat(result.format()).isEqualTo("markdown");
        assertThat(result.usedModel()).isFalse();
    }

    @Test
    void unknownBotIdFallsBackToContentRouting() {
        BotRouteResult result = router(null)
                .route("u1", "画一个系统架构图", null, "missing-bot").block();
        assertThat(result.format()).isEqualTo("architecture");
    }

    @Test
    void emptyPromptStillReturnsSafeDefault() {
        BotRouteResult result = route("");
        assertThat(result.format()).isEqualTo("markdown");
        assertThat(result.botId()).isNotBlank();
    }
}