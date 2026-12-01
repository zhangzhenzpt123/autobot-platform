package com.example.grokbot.deliverable.architecture;

import com.example.grokbot.common.util.JsonUtils;
import com.example.grokbot.common.util.Texts;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Canonical, editable system architecture diagram.
 *
 * <p>The model is intentionally technology neutral: groups are logical zones (client, edge,
 * services, data, platform), nodes are components and edges are interactions. Layout is computed
 * from the model, but node {@code x}/{@code y} coordinates can be supplied for manual refinement
 * (set {@code style.layout=manual}). The same model renders to the console SVG preview, to an
 * editable draw.io mxfile and to a standalone SVG artifact.
 *
 * <p>This schema is inspired by the C4 model and by open-source diagram tools (D2, PlantUML/C4,
 * Structurizr, draw.io, Excalidraw, Mermaid). A skill or an MCP server can generate/modify this
 * JSON, while the built-in renderers guarantee a polished result without external services.
 */
public record ArchitectureDocument(String title, String description, Style style,
        List<Group> groups, List<Node> nodes, List<Edge> edges) {

    public ArchitectureDocument {
        title = Texts.isBlank(title) ? "系统架构图" : title.strip();
        description = description == null ? "" : description.strip();
        style = style == null ? Style.defaultStyle() : style;
        groups = groups == null ? List.of() : List.copyOf(groups);
        nodes = nodes == null ? List.of() : List.copyOf(nodes);
        edges = edges == null ? List.of() : List.copyOf(edges);
    }

    public record Style(String theme, String layout, String direction, boolean showLegend) {
        public Style {
            theme = defaultValue(theme, "blueprint");
            layout = defaultValue(layout, "layered");
            direction = defaultValue(direction, "LR").toUpperCase(Locale.ROOT);
        }

        public static Style defaultStyle() {
            return new Style("blueprint", "layered", "LR", true);
        }
    }

    public record Group(String id, String title, String kind, String tone, String description) {
        public Group {
            id = defaultValue(id, "group");
            title = defaultValue(title, "未命名区域");
            kind = defaultValue(kind, "zone");
            tone = defaultValue(tone, "slate");
            description = description == null ? "" : description.strip();
        }
    }

    public record Node(String id, String title, String subtitle, String group, String kind,
            String icon, String tech, Double x, Double y, List<String> tags) {
        public Node {
            id = defaultValue(id, "node");
            title = defaultValue(title, "未命名组件");
            subtitle = subtitle == null ? "" : subtitle.strip();
            group = defaultValue(group, "");
            kind = defaultValue(kind, "service").toLowerCase(Locale.ROOT);
            icon = icon == null ? "" : icon.strip();
            tech = tech == null ? "" : tech.strip();
            tags = tags == null ? List.of() : List.copyOf(tags);
        }
    }

    public record Edge(String id, String from, String to, String label, String kind,
            String protocol) {
        public Edge {
            id = defaultValue(id, "edge");
            from = defaultValue(from, "");
            to = defaultValue(to, "");
            label = label == null ? "" : label.strip();
            kind = defaultValue(kind, "sync").toLowerCase(Locale.ROOT);
            protocol = protocol == null ? "" : protocol.strip();
        }
    }

    // ------------------------------------------------------------------
    // Parsing / serialization
    // ------------------------------------------------------------------

    public static ArchitectureDocument parse(String json, String fallbackTitle) {
        if (json == null || json.isBlank()) {
            throw new IllegalArgumentException("Architecture JSON is empty");
        }
        JsonNode root;
        try {
            root = JsonUtils.read(json.strip());
        } catch (RuntimeException error) {
            throw new IllegalArgumentException("Invalid architecture JSON: " + error.getMessage(),
                    error);
        }
        if (!root.isObject()) {
            throw new IllegalArgumentException("Architecture JSON must be an object");
        }
        String type = root.path("type").asText("");
        if (!type.isBlank() && !"architecture".equalsIgnoreCase(type)) {
            throw new IllegalArgumentException("Expected type=architecture, got " + type);
        }
        String title = root.path("title").asText("");
        if (title.isBlank()) {
            title = Texts.isBlank(fallbackTitle) ? "系统架构图" : fallbackTitle;
        }
        JsonNode styleNode = root.path("style");
        Style style = new Style(
                styleNode.path("theme").asText("blueprint"),
                styleNode.path("layout").asText("layered"),
                styleNode.path("direction").asText("LR"),
                styleNode.path("showLegend").asBoolean(true));
        List<Group> groups = new ArrayList<>();
        Set<String> groupIds = new LinkedHashSet<>();
        for (JsonNode item : root.path("groups")) {
            if (!item.isObject()) {
                continue;
            }
            Group group = new Group(item.path("id").asText("group-" + (groups.size() + 1)),
                    item.path("title").asText("未命名区域"),
                    item.path("kind").asText("zone"), item.path("tone").asText("slate"),
                    item.path("description").asText(""));
            if (groupIds.add(group.id())) {
                groups.add(group);
            }
        }
        List<Node> nodes = new ArrayList<>();
        Set<String> nodeIds = new LinkedHashSet<>();
        for (JsonNode item : root.path("nodes")) {
            if (!item.isObject()) {
                continue;
            }
            String id = item.path("id").asText("node-" + (nodes.size() + 1));
            if (!nodeIds.add(id)) {
                continue;
            }
            List<String> tags = new ArrayList<>();
            for (JsonNode tag : item.path("tags")) {
                if (!tag.asText("").isBlank()) {
                    tags.add(tag.asText());
                }
            }
            nodes.add(new Node(id, item.path("title").asText("未命名组件"),
                    item.path("subtitle").asText(""), item.path("group").asText(""),
                    item.path("kind").asText("service"), item.path("icon").asText(""),
                    item.path("tech").asText(""),
                    item.has("x") && item.path("x").isNumber() ? item.path("x").asDouble() : null,
                    item.has("y") && item.path("y").isNumber() ? item.path("y").asDouble() : null,
                    tags));
        }
        if (nodes.isEmpty()) {
            throw new IllegalArgumentException("Architecture must contain at least one node");
        }
        Set<String> knownNodes = nodeIds;
        List<Edge> edges = new ArrayList<>();
        Set<String> edgeIds = new LinkedHashSet<>();
        int index = 0;
        for (JsonNode item : root.path("edges")) {
            if (!item.isObject()) {
                continue;
            }
            String from = item.path("from").asText("");
            String to = item.path("to").asText("");
            if (!knownNodes.contains(from) || !knownNodes.contains(to) || from.equals(to)) {
                continue;
            }
            String id = item.path("id").asText("edge-" + (++index));
            if (!edgeIds.add(id)) {
                continue;
            }
            edges.add(new Edge(id, from, to, item.path("label").asText(""),
                    item.path("kind").asText("sync"), item.path("protocol").asText("")));
        }
        return new ArchitectureDocument(title, root.path("description").asText(""), style,
                groups, nodes, edges);
    }

    public String toJson() {
        ObjectNode root = JsonUtils.mapper().createObjectNode();
        root.put("type", "architecture");
        root.put("version", "1.0");
        root.put("title", title);
        if (!description.isBlank()) {
            root.put("description", description);
        }
        ObjectNode styleNode = root.putObject("style");
        styleNode.put("theme", style.theme());
        styleNode.put("layout", style.layout());
        styleNode.put("direction", style.direction());
        styleNode.put("showLegend", style.showLegend());
        ArrayNode groupArray = root.putArray("groups");
        for (Group group : groups) {
            ObjectNode item = groupArray.addObject();
            item.put("id", group.id());
            item.put("title", group.title());
            item.put("kind", group.kind());
            item.put("tone", group.tone());
            if (!group.description().isBlank()) {
                item.put("description", group.description());
            }
        }
        ArrayNode nodeArray = root.putArray("nodes");
        for (Node node : nodes) {
            ObjectNode item = nodeArray.addObject();
            item.put("id", node.id());
            item.put("title", node.title());
            item.put("group", node.group());
            item.put("kind", node.kind());
            if (!node.subtitle().isBlank()) {
                item.put("subtitle", node.subtitle());
            }
            if (!node.tech().isBlank()) {
                item.put("tech", node.tech());
            }
            if (!node.icon().isBlank()) {
                item.put("icon", node.icon());
            }
            if (node.x() != null) {
                item.put("x", node.x());
            }
            if (node.y() != null) {
                item.put("y", node.y());
            }
            if (!node.tags().isEmpty()) {
                ArrayNode tags = item.putArray("tags");
                node.tags().forEach(tags::add);
            }
        }
        ArrayNode edgeArray = root.putArray("edges");
        for (Edge edge : edges) {
            ObjectNode item = edgeArray.addObject();
            item.put("id", edge.id());
            item.put("from", edge.from());
            item.put("to", edge.to());
            item.put("label", edge.label());
            item.put("kind", edge.kind());
            if (!edge.protocol().isBlank()) {
                item.put("protocol", edge.protocol());
            }
        }
        try {
            return JsonUtils.mapper().writerWithDefaultPrettyPrinter().writeValueAsString(root);
        } catch (Exception error) {
            throw new IllegalStateException("Unable to serialize architecture", error);
        }
    }

    // ------------------------------------------------------------------
    // Deterministic fallback used when the model did not return JSON
    // ------------------------------------------------------------------

    public static ArchitectureDocument defaultFor(String title, String subtitle,
            List<String> serviceNames) {
        return defaultFor(title, subtitle, subtitle, serviceNames);
    }

    /**
     * Rich reference architecture used when the model did not return JSON. It is domain-aware:
     * AI/Agent, commerce and generic platform prompts get different service and data components.
     */
    public static ArchitectureDocument defaultFor(String title, String description, String prompt,
            List<String> serviceNames) {
        String context = ((title == null ? "" : title) + " " + (description == null ? "" : description)
                + " " + (prompt == null ? "" : prompt)).toLowerCase(Locale.ROOT);
        boolean ai = contains(context, "客服", "智能体", "agent", "rag", "大模型", "llm", "对话",
                "知识库", "customer");
        boolean commerce = contains(context, "电商", "零售", "订单", "支付", "库存", "commerce");
        List<Group> groups = new ArrayList<>();
        groups.add(new Group("client", "客户端", "zone", "blue", "Web / 移动端 / 开放平台"));
        groups.add(new Group("edge", "接入层", "zone", "violet", "CDN、负载均衡、网关与认证"));
        groups.add(new Group("service", ai ? "应用服务" : "服务层", "zone", "teal",
                "领域服务与核心业务编排"));
        if (ai) {
            groups.add(new Group("ai", "AI 能力", "zone", "cyan", "Agent、RAG、模型与评测"));
        }
        groups.add(new Group("data", "数据层", "zone", "amber", "关系库、缓存、消息与对象存储"));
        groups.add(new Group("platform", "平台与可观测", "zone", "slate",
                "监控、审计、安全与持续交付"));
        List<Node> nodes = new ArrayList<>();
        add(nodes, "web", "Web 控制台", "运营、配置与租户入口", "client", "client", "React / TypeScript",
                "SPA");
        add(nodes, "mobile", "移动端 H5", "坐席与客户移动入口", "client", "mobile", "React Native",
                null);
        add(nodes, "openapi", "开放 API", "第三方系统集成", "client", "external", "REST / Webhook",
                "OpenAPI");
        add(nodes, "cdn", "CDN / WAF", "静态加速与边缘防护", "edge", "cdn", "边缘节点", null);
        add(nodes, "lb", "负载均衡", "多可用区流量分发", "edge", "gateway", "L4/L7", null);
        add(nodes, "gateway", "API 网关", "鉴权、限流、路由与灰度", "edge", "gateway",
                "Kong / Envoy", "REST");
        add(nodes, "identity", "身份与权限", "OIDC / RBAC / 多租户", "edge", "security",
                "OAuth 2.1", null);
        List<String> services = meaningfulServices(serviceNames);
        if (services.isEmpty()) {
            services = ai ? List.of("会话服务", "工单服务", "知识服务", "质检服务")
                    : commerce ? List.of("订单服务", "商品服务", "库存服务", "支付服务")
                            : List.of("任务运行时", "交付物服务", "通知服务", "计费服务");
        }
        int index = 0;
        for (String service : services) {
            add(nodes, "svc-" + (++index), service, "领域服务", "service", "service",
                    "Spring Boot", null);
        }
        add(nodes, "tenant", "租户与配置", "多租户隔离、配额与开关", "service", "platform",
                "配置中心", null);
        if (ai) {
            add(nodes, "agent", "Agent 编排", "多轮对话、工具调用与转人工", "ai", "agent",
                    "AgentScope", "LLM");
            add(nodes, "rag", "RAG 检索", "切分、召回、重排与引用", "ai", "service",
                    "Hybrid Search", null);
            add(nodes, "vector", "向量数据库", "知识向量与多路召回", "ai", "database",
                    "Milvus / pgvector", null);
            add(nodes, "model", "模型网关", "多模型路由、限流与降级", "ai", "llm",
                    "DeepSeek / OpenAI", null);
            add(nodes, "eval", "评测与提示词", "离线评测、回归与灰度", "ai", "observability",
                    "Eval Pipeline", null);
        } else {
            add(nodes, "workflow", "工作流引擎", "任务编排、状态机与补偿", "service", "service",
                    "Temporal", null);
            add(nodes, "integration", "集成适配", "第三方系统与 Webhook", "service", "external",
                    "Connector", null);
        }
        add(nodes, "postgres", "PostgreSQL", "核心业务与事务数据", "data", "database",
                "主从 + 备份", null);
        add(nodes, "redis", "Redis", "缓存、会话与分布式锁", "data", "cache", "Cluster", null);
        add(nodes, "kafka", "Kafka", "事件总线与异步解耦", "data", "queue", "多分区", "Event");
        add(nodes, "objects", "对象存储", "交付物、附件与审计归档", "data", "storage", "S3 兼容",
                null);
        add(nodes, "warehouse", "数据仓库", "指标、报表与运营分析", "data", "database",
                "ClickHouse", null);
        add(nodes, "observability", "可观测平台", "指标、日志、Trace 与告警", "platform",
                "observability", "OpenTelemetry", null);
        add(nodes, "audit", "审计与合规", "操作留痕、脱敏与合规检查", "platform", "security",
                "Audit Log", null);
        add(nodes, "cicd", "CI/CD", "构建、发布、灰度和回滚", "platform", "platform",
                "GitHub Actions", null);
        add(nodes, "secrets", "密钥管理", "凭证托管与轮换", "platform", "security", "Vault",
                null);

        List<Edge> edges = new ArrayList<>();
        int edge = 0;
        edges.add(new Edge("e" + (++edge), "web", "cdn", "HTTPS", "sync", "HTTPS"));
        edges.add(new Edge("e" + (++edge), "mobile", "cdn", "HTTPS", "sync", "HTTPS"));
        edges.add(new Edge("e" + (++edge), "openapi", "gateway", "REST", "sync", "HTTPS"));
        edges.add(new Edge("e" + (++edge), "cdn", "lb", "回源", "sync", "HTTP"));
        edges.add(new Edge("e" + (++edge), "lb", "gateway", "转发", "sync", "HTTP"));
        edges.add(new Edge("e" + (++edge), "gateway", "identity", "鉴权", "sync", "OIDC"));
        for (int i = 1; i <= index; i++) {
            edges.add(new Edge("e" + (++edge), "gateway", "svc-" + i, "REST", "sync", "HTTP"));
            edges.add(new Edge("e" + (++edge), "svc-" + i, "postgres", "读写", "data", "SQL"));
            edges.add(new Edge("e" + (++edge), "svc-" + i, "redis", "缓存", "data", "RESP"));
            edges.add(new Edge("e" + (++edge), "svc-" + i, "kafka", "事件", "async", "Kafka"));
        }
        edges.add(new Edge("e" + (++edge), "gateway", "tenant", "租户解析", "sync", "gRPC"));
        if (ai) {
            edges.add(new Edge("e" + (++edge), "gateway", "agent", "对话请求", "sync", "HTTP"));
            edges.add(new Edge("e" + (++edge), "agent", "rag", "检索", "sync", "gRPC"));
            edges.add(new Edge("e" + (++edge), "rag", "vector", "向量召回", "data", "gRPC"));
            edges.add(new Edge("e" + (++edge), "agent", "model", "推理", "sync", "HTTPS"));
            edges.add(new Edge("e" + (++edge), "model", "eval", "评测样本", "async", "Batch"));
            edges.add(new Edge("e" + (++edge), "svc-1", "rag", "知识同步", "data", "gRPC"));
        } else {
            edges.add(new Edge("e" + (++edge), "gateway", "workflow", "任务编排", "sync", "HTTP"));
            edges.add(new Edge("e" + (++edge), "workflow", "integration", "外部调用", "sync",
                    "HTTPS"));
        }
        edges.add(new Edge("e" + (++edge), "kafka", "warehouse", "入仓", "async", "CDC"));
        edges.add(new Edge("e" + (++edge), "svc-1", "objects", "产物存储", "data", "S3"));
        edges.add(new Edge("e" + (++edge), "observability", ai ? "agent" : "workflow", "Trace",
                "data", "OTLP"));
        edges.add(new Edge("e" + (++edge), "audit", "gateway", "审计事件", "async", "Kafka"));
        edges.add(new Edge("e" + (++edge), "cicd", "svc-1", "发布", "async", "CI/CD"));
        edges.add(new Edge("e" + (++edge), "secrets", "gateway", "凭证", "sync", "mTLS"));
        return new ArchitectureDocument(title, description, Style.defaultStyle(), groups, nodes,
                edges);
    }

    private static void add(List<Node> nodes, String id, String title, String subtitle,
            String group, String kind, String tech, String tag) {
        List<String> tags = tag == null ? List.of() : List.of(tag);
        nodes.add(new Node(id, title, subtitle, group, kind, kind, tech, null, null, tags));
    }

    private static List<String> meaningfulServices(List<String> serviceNames) {
        if (serviceNames == null || serviceNames.isEmpty()) {
            return List.of();
        }
        Set<String> generic = Set.of("背景与目标", "关键洞察", "方案设计", "实施路径", "指标与验收",
                "风险与应对", "结论与下一步", "执行摘要", "市场与用户", "痛点与机会", "产品方案",
                "技术架构", "差异化与壁垒", "商业模式与增长", "路线图与里程碑", "风险与下一步",
                "关键能力", "关键要点", "内容概览", "行程总览", "行前准备", "每日行程",
                "美食与体验", "预算与预订", "实用贴士与风险");
        List<String> values = new ArrayList<>();
        for (String name : serviceNames) {
            if (name == null || name.isBlank() || generic.contains(name.strip())) {
                continue;
            }
            String value = name.strip();
            if (value.length() <= 14 && !values.contains(value) && values.size() < 5) {
                values.add(value);
            }
        }
        return values;
    }

    private static boolean contains(String text, String... keywords) {
        for (String keyword : keywords) {
            if (text.contains(keyword)) {
                return true;
            }
        }
        return false;
    }

    private static String defaultValue(String value, String fallback) {
        return value == null || value.isBlank() ? fallback : value.strip();
    }

    public Map<String, Node> nodesById() {
        Map<String, Node> map = new LinkedHashMap<>();
        for (Node node : nodes) {
            map.put(node.id(), node);
        }
        return map;
    }
}
