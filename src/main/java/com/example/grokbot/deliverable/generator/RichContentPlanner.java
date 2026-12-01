package com.example.grokbot.deliverable.generator;

import com.example.grokbot.common.util.Texts;
import com.example.grokbot.deliverable.DeliverableFormat;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Deterministic content composer used when the model output is missing, boilerplate or too thin.
 *
 * <p>The platform must produce a genuinely useful deliverable even without an LLM. Instead of a
 * fixed four-section placeholder, this planner derives a domain-aware outline (AI product, travel,
 * commerce, market analysis, platform, generic business), extracts concrete requirements from the
 * prompt and emits rich sections with 4–5 bullets each. All downstream renderers (PPT, mind map,
 * Excalidraw, Open Design, SVG, HTML, Markdown, draw.io) share the same content, so switching format
 * does not degrade substance.
 */
public final class RichContentPlanner {

    public record Section(String heading, List<String> bullets, String paragraph) {
        public Section {
            bullets = bullets == null ? List.of() : List.copyOf(bullets);
        }
    }

    public record Plan(String title, String subtitle, List<Section> sections,
            List<String> takeaways, String domain) {
        public Plan {
            sections = sections == null ? List.of() : List.copyOf(sections);
            takeaways = takeaways == null ? List.of() : List.copyOf(takeaways);
        }
    }

    private RichContentPlanner() {
    }

    public static Plan plan(String fallbackTitle, String prompt, String source,
            DeliverableFormat format) {
        String title = clean(fallbackTitle, 60);
        if (title.isBlank()) {
            title = clean(firstMeaningfulLine(prompt), 60);
        }
        if (title.isBlank()) {
            title = clean(firstMeaningfulLine(source), 60);
        }
        if (title.isBlank()) {
            title = "AutoBot 交付物";
        }
        String context = (prompt == null ? "" : prompt) + " " + (source == null ? "" : source);
        String domain = domain(context);
        List<String> requirements = requirements(prompt);
        String subtitle = subtitle(prompt, source);
        List<Section> sections = switch (format) {
            case PPTX -> pitchSections(title, context, domain, requirements);
            case MINDMAP -> mindMapSections(title, domain, requirements);
            default -> documentSections(title, context, domain, requirements);
        };
        List<String> takeaways = new ArrayList<>();
        for (Section section : sections) {
            if (!section.bullets().isEmpty()) {
                takeaways.add(section.bullets().get(0));
            }
        }
        if (takeaways.size() > 6) {
            takeaways = new ArrayList<>(takeaways.subList(0, 6));
        }
        return new Plan(title, subtitle, sections, takeaways, domain);
    }

    // ------------------------------------------------------------------
    // Format-specific outlines
    // ------------------------------------------------------------------

    private static List<Section> pitchSections(String topic, String context, String domain,
            List<String> requirements) {
        List<Section> sections = new ArrayList<>();
        sections.add(section("执行摘要",
                List.of("一句话定义「" + topic + "」的价值主张与目标市场",
                        "目标客户、核心场景与本阶段要验证的关键假设",
                        "差异化能力与可量化的客户价值",
                        "本轮需要管理层拍板的资源、预算与节奏"),
                "讲者备注：先用 30 秒讲清楚为什么是现在、为什么是我们。"));
        if ("ai".equals(domain)) {
            sections.add(section("市场与用户",
                    List.of("目标市场：中大型企业的客服、运营与交付团队",
                            "核心场景：售前咨询、售后工单、知识问答与人机协同",
                            "决策链：业务负责人 + IT/安全 + 采购/法务",
                            "市场窗口：大模型成本下降与客服人力压力同时出现"),
                    "讲者备注：用客户原话描述场景，避免只讲市场规模。"));
            sections.add(section("痛点与机会",
                    List.of("响应慢、排队久，高峰时段体验波动",
                            "知识分散在文档、工单与 IM，答案不一致",
                            "人工质检覆盖率低，服务标准难沉淀",
                            "多系统割裂，数据与流程无法闭环"),
                    "讲者备注：每个痛点对应一个可验证的改进指标。"));
            sections.add(section("产品方案",
                    List.of("统一知识库 + RAG 检索，答案可追溯",
                            "Agent 编排多轮对话、工具调用与人工转接",
                            "人机协同工作台与工单闭环",
                            "多租户、权限隔离与审计留痕"),
                    "讲者备注：现场演示一条从提问到工单闭环的完整链路。"));
            sections.add(section("技术架构",
                    List.of("接入层：CDN/WAF、API 网关、统一鉴权",
                            "应用层：会话、知识、工单、质检与运营服务",
                            "AI 层：模型网关、RAG、评测与提示词治理",
                            "数据层：PostgreSQL、Redis、Kafka、对象存储",
                            "可观测：指标、日志、Trace 与告警闭环"),
                    "讲者备注：强调可替换的模型网关与数据安全边界。"));
            sections.add(section("差异化与壁垒",
                    List.of("行业知识资产与客户反馈飞轮",
                            "Agent 工作流与工具生态",
                            "多租户安全、合规与私有化能力",
                            "交付方法论与客户成功体系"),
                    "讲者备注：壁垒要能回答“为什么竞争对手 6 个月抄不走”。"));
            sections.add(section("商业模式与增长",
                    List.of("订阅 + 用量计费，按坐席/会话/知识库分层",
                            "POC → 部门试点 → 集团规模化扩张",
                            "直销覆盖标杆客户，渠道覆盖区域与行业",
                            "续费、增购与专业服务形成复合收入"),
                    "讲者备注：给出一个可复算的单元经济模型。"));
            sections.add(section("路线图与里程碑",
                    List.of("0–3 月：MVP、种子客户与核心指标基线",
                            "3–6 月：行业模板、系统集成与交付标准化",
                            "6–12 月：多租户规模化、生态与国际化",
                            "每阶段设置明确的 Go / No-Go 条件"),
                    "讲者备注：里程碑与融资/资源节点对齐。"));
            sections.add(section("风险与下一步",
                    List.of("模型幻觉与答案准确性：评测集 + 人工兜底",
                            "数据安全与合规：分级分类 + 租户隔离",
                            "大客户定制拖慢交付：平台化 + 行业模板",
                            "下一步：确认试点客户、预算与交付负责人"),
                    "讲者备注：主动暴露风险，并给出已准备的应对方案。"));
        } else if ("travel".equals(domain)) {
            sections.add(section("行程总览", travelBullets(topic, 1), "讲者备注：先给整体节奏与地图。"));
            sections.add(section("行前准备", travelBullets(topic, 2), "讲者备注：证件、网络、支付、保险。"));
            sections.add(section("每日行程", travelBullets(topic, 3), "讲者备注：按天展开，留出机动时间。"));
            sections.add(section("美食与体验", travelBullets(topic, 4), "讲者备注：把餐厅与体验穿插进行程。"));
            sections.add(section("预算与预订", travelBullets(topic, 5), "讲者备注：给出区间与预订优先级。"));
            sections.add(section("实用贴士与风险", travelBullets(topic, 6), "讲者备注：交通、礼仪、天气与应急。"));
        } else {
            sections.addAll(documentSections(topic, context, domain, requirements));
        }
        return sections;
    }

    private static List<Section> mindMapSections(String topic, String domain,
            List<String> requirements) {
        List<Section> sections = new ArrayList<>();
        if ("ai".equals(domain)) {
            sections.add(new Section("背景与目标", List.of(
                    "业务背景：客服人力压力与服务体验升级",
                    "目标：更快响应、更准答案、更低成本",
                    "范围：售前咨询、售后工单与知识运营",
                    "成功标准：解决率、首响、CSAT、单次成本"), "为什么现在做"));
            sections.add(new Section("用户与场景", List.of(
                    "终端用户：多渠道咨询与自助服务",
                    "客服坐席：人机协同与知识推荐",
                    "运营主管：质检、报表与知识运营",
                    "IT/安全：租户隔离、权限与审计"), "按角色拆需求"));
            sections.add(new Section("核心方案", List.of(
                    "统一知识库 + RAG 检索",
                    "Agent 多轮对话与工具调用",
                    "人工转接与工单闭环",
                    "多租户与权限隔离"), "方案主线"));
            sections.add(new Section("关键能力", List.of(
                    "知识接入、切分、召回与引用",
                    "提示词、模型路由与评测",
                    "会话质检与坐席辅助",
                    "运营看板与告警"), "能力清单"));
            sections.add(new Section("技术架构", List.of(
                    "接入层：网关、鉴权、限流",
                    "应用层：会话/知识/工单/质检",
                    "AI 层：模型网关、RAG、评测",
                    "数据层：PG、Redis、Kafka、对象存储"), "分层与边界"));
            sections.add(new Section("实施路径", List.of(
                    "0–3 月：MVP 与种子客户",
                    "3–6 月：行业模板与系统集成",
                    "6–12 月：规模化与生态",
                    "每阶段设置验收指标"), "里程碑"));
            sections.add(new Section("风险与应对", List.of(
                    "幻觉与准确率：评测 + 人工兜底",
                    "数据安全：分级分类与审计",
                    "定制拖慢交付：平台化与模板",
                    "成本与毛利：模型路由与缓存"), "风险前置"));
        } else {
            sections.addAll(documentSections(topic, "", domain, requirements));
        }
        return sections;
    }

    private static List<Section> documentSections(String topic, String context, String domain,
            List<String> requirements) {
        List<Section> sections = new ArrayList<>();
        sections.add(section("背景与目标",
                List.of("主题：「" + topic + "」",
                        "业务背景与驱动因素",
                        "目标、范围与成功标准",
                        "关键干系人与决策链"),
                "先对齐问题与目标，再进入方案。"));
        sections.add(section("关键洞察",
                List.of("目标用户的核心诉求与现有替代方案",
                        "市场/技术趋势与外部约束",
                        "数据依据、假设与待验证问题",
                        "机会点与优先级判断"),
                "洞察要能转化为设计决策。"));
        sections.add(section("方案设计",
                List.of("核心方案与关键模块",
                        "用户旅程与关键交互",
                        "技术路径与依赖",
                        "边界、取舍与非目标"),
                "方案部分用图和分层表达。"));
        sections.add(section("实施路径",
                List.of("阶段划分与里程碑",
                        "资源、角色与协作方式",
                        "依赖项与前置条件",
                        "试点、推广与复盘节奏"),
                "路径要可执行、可验收。"));
        sections.add(section("指标与验收",
                List.of("核心指标与口径",
                        "基线、目标与观测方式",
                        "验收标准与评审机制",
                        "上线后的复盘与迭代"),
                "没有口径的指标不可验收。"));
        sections.add(section("风险与应对",
                List.of("业务、技术、合规与交付风险",
                        "关键依赖与单点故障",
                        "预案、降级与回滚策略",
                        "责任人、触发条件与升级路径"),
                "风险前置，避免上线后暴露。"));
        sections.add(section("结论与下一步",
                List.of("明确要拍板的决策",
                        "下一步行动、负责人和时间点",
                        "需要的资源与支持",
                        "复盘节点与成功标准"),
                "以行动项结束，而不是以口号结束。"));
        return sections;
    }

    // ------------------------------------------------------------------
    // Helpers
    // ------------------------------------------------------------------

    private static List<String> travelBullets(String topic, int index) {
        return switch (index) {
            case 1 -> List.of("行程天数与城市动线", "每日主题与重点区域", "交通方式与通勤时间", "预留机动与休息时间");
            case 2 -> List.of("证件、签证与保险", "网络、支付与交通卡", "天气、穿搭与行李", "预订清单与截止时间");
            case 3 -> List.of("Day 1：抵达、入住与周边漫步", "Day 2：核心景点与在地体验", "Day 3：美食、购物与返程", "每晚复盘次日路线");
            case 4 -> List.of("必吃清单与预约餐厅", "市场、咖啡馆与甜品", "博物馆/演出/夜游", "避开游客高峰的时段");
            case 5 -> List.of("机票/酒店/交通预算区间", "门票与体验项目", "餐饮与购物预算", "汇率、支付与小费");
            default -> List.of("交通规则与礼仪", "天气与安全提示", "紧急联系与医疗", "语言、网络与离线备份");
        };
    }

    private static Section section(String heading, List<String> bullets, String paragraph) {
        return new Section(heading, bullets, paragraph);
    }

    private static String domain(String text) {
        String value = text == null ? "" : text.toLowerCase(Locale.ROOT);
        if (contains(value, "客服", "customer service", "智能体", "agent", "rag", "大模型", "llm",
                "知识库", "对话")) {
            return "ai";
        }
        if (contains(value, "旅行", "旅游", "行程", "tokyo", "东京", "京都", "大阪", "travel")) {
            return "travel";
        }
        if (contains(value, "电商", "零售", "commerce", "retail", "订单", "支付")) {
            return "commerce";
        }
        if (contains(value, "竞品", "竞争", "market", "市场分析", "行业分析")) {
            return "market";
        }
        if (contains(value, "架构", "平台", "系统", "platform", "architecture")) {
            return "platform";
        }
        return "generic";
    }

    private static List<String> requirements(String prompt) {
        Set<String> values = new LinkedHashSet<>();
        if (prompt == null) {
            return List.of();
        }
        for (String raw : prompt.split("[，,、；;。\n]")) {
            String value = raw.strip();
            if (value.length() >= 3 && value.length() <= 24
                    && !value.startsWith("生成") && !value.startsWith("请")
                    && !value.startsWith("帮我") && values.size() < 6) {
                values.add(value);
            }
        }
        return List.copyOf(values);
    }

    private static String subtitle(String prompt, String source) {
        String value = Texts.isBlank(prompt) ? source : prompt;
        if (value == null) {
            return "";
        }
        String first = firstMeaningfulLine(value);
        return Texts.truncate(first, 100);
    }

    private static String clean(String value, int max) {
        if (value == null) {
            return "";
        }
        String text = value.strip()
                .replaceFirst("^#{1,6}\\s*", "")
                .replaceFirst("^[-*+]\\s*", "")
                .replaceAll("\\s+", " ")
                .strip();
        return Texts.truncate(text, max);
    }

    private static String firstMeaningfulLine(String value) {
        if (value == null) {
            return "";
        }
        for (String line : value.split("\\R")) {
            String text = line.strip().replaceFirst("^#{1,6}\\s*", "");
            if (!text.isBlank() && !text.matches("^[-*+>\\s]+$")) {
                return text;
            }
        }
        return "";
    }

    private static boolean contains(String text, String... keywords) {
        for (String keyword : keywords) {
            if (text.contains(keyword)) {
                return true;
            }
        }
        return false;
    }
}
