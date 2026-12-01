package com.example.grokbot.tool.mcp;

import com.example.grokbot.common.enums.RiskLevel;
import com.example.grokbot.common.error.InvalidRequestException;
import com.example.grokbot.common.util.JsonUtils;
import com.example.grokbot.common.util.Texts;
import com.example.grokbot.tool.ToolRegistry;
import com.example.grokbot.tool.domain.ToolCategory;
import com.example.grokbot.tool.domain.ToolDefinition;
import com.example.grokbot.tool.executor.ToolDefinitions;
import com.example.grokbot.tool.executor.ToolExecutorCatalog;
import io.modelcontextprotocol.client.McpClient;
import io.modelcontextprotocol.client.McpSyncClient;
import io.modelcontextprotocol.client.transport.HttpClientSseClientTransport;
import io.modelcontextprotocol.client.transport.HttpClientStreamableHttpTransport;
import io.modelcontextprotocol.client.transport.ServerParameters;
import io.modelcontextprotocol.client.transport.StdioClientTransport;
import io.modelcontextprotocol.json.McpJsonMapper;
import io.modelcontextprotocol.json.jackson.JacksonMcpJsonMapper;
import io.modelcontextprotocol.spec.McpClientTransport;
import io.modelcontextprotocol.spec.McpSchema;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;

/**
 * MCP tool sync. Servers are declared under {@code grokbot.tool.mcp.servers} (stdio or SSE); for
 * every server it lists the remote tools once at startup/first sync and registers a
 * {@link ToolDefinition} (category MCP) plus a {@link McpToolExecutor}. The integration is disabled
 * by default, so the default path never spawns processes or opens network connections. Failures are
 * isolated per server: one broken server never blocks the others or the application startup.
 */
@Service
public class McpToolSyncService implements ToolSyncService {

    private static final Logger log = LoggerFactory.getLogger(McpToolSyncService.class);

    private final McpProperties properties;
    private final ToolRegistry registry;
    private final ToolExecutorCatalog catalog;
    private final Map<String, McpSyncClient> clients = new ConcurrentHashMap<>();
    private final Map<String, Set<String>> toolIdsByServer = new ConcurrentHashMap<>();
    private final McpJsonMapper jsonMapper = new JacksonMcpJsonMapper(JsonUtils.mapper());

    public McpToolSyncService(McpProperties properties, ToolRegistry registry,
            ToolExecutorCatalog catalog) {
        this.properties = properties;
        this.registry = registry;
        this.catalog = catalog;
    }

    @Override
    public Mono<Integer> syncAll() {
        if (!properties.isEnabled()) {
            log.debug("MCP tool sync disabled (grokbot.tool.mcp.enabled=false)");
            return Mono.just(0);
        }
        List<McpProperties.Server> servers = properties.getServers() == null
                ? List.of() : properties.getServers();
        return Flux.fromIterable(servers)
                .filter(McpProperties.Server::isEnabled)
                .concatMap(server -> syncServer(server)
                        .onErrorResume(error -> {
                            log.warn("MCP server '{}' sync failed: {}", server.getName(),
                                    error.toString());
                            return Mono.just(0);
                        }))
                .reduce(0, Integer::sum)
                .subscribeOn(Schedulers.boundedElastic());
    }

    @EventListener(ApplicationReadyEvent.class)
    public void syncOnStartup() {
        if (!properties.isEnabled()) {
            return;
        }
        syncAll().subscribe(count -> log.info("MCP tool sync registered {} tools", count),
                error -> log.warn("MCP tool sync failed: {}", error.toString()));
    }

    @jakarta.annotation.PreDestroy
    public void closeClients() {
        clients.forEach((name, client) -> {
            try {
                client.close();
            } catch (RuntimeException error) {
                log.debug("Closing MCP client '{}' failed: {}", name, error.toString());
            }
        });
        clients.clear();
    }

    /**
     * Connects one server, discovers its tools and registers definitions + executors. Re-syncing a
     * server first removes the tools registered by the previous connection so deleted remote tools
     * disappear from the catalog.
     */
    public Mono<Integer> syncServer(McpProperties.Server server) {
        return Mono.fromCallable(() -> syncServerBlocking(server))
                .subscribeOn(Schedulers.boundedElastic());
    }

    private int syncServerBlocking(McpProperties.Server server) {
        String serverName = Texts.isBlank(server.getName()) ? "mcp" : server.getName().strip();
        unregisterServer(serverName);
        McpSyncClient client = createClient(server);
        client.initialize();
        clients.put(serverName, client);
        int registered = 0;
        String cursor = null;
        do {
            McpSchema.ListToolsResult page = Texts.isBlank(cursor) ? client.listTools()
                    : client.listTools(cursor);
            for (McpSchema.Tool tool : page.tools()) {
                registerTool(serverName, server, client, tool);
                registered++;
            }
            cursor = page.nextCursor();
        } while (!Texts.isBlank(cursor));
        log.info("MCP server '{}' registered {} tools", serverName, registered);
        return registered;
    }

    private void registerTool(String serverName, McpProperties.Server server, McpSyncClient client,
            McpSchema.Tool tool) {
        String toolId = "mcp." + Texts.slug(serverName) + "." + sanitize(tool.name());
        Map<String, Object> config = new LinkedHashMap<>();
        config.put("server", serverName);
        config.put("remoteTool", tool.name());
        config.put("transport", server.getTransport());
        Map<String, Object> propertiesMap = tool.inputSchema() == null || tool.inputSchema().properties() == null
                ? Map.of() : tool.inputSchema().properties();
        List<String> required = tool.inputSchema() == null || tool.inputSchema().required() == null
                ? List.of() : tool.inputSchema().required();
        ToolDefinition definition = ToolDefinitions.of(toolId,
                Texts.isBlank(tool.title()) ? tool.name() : tool.title(),
                Texts.isBlank(tool.description())
                        ? "MCP tool " + tool.name() + " from server " + serverName
                        : tool.description(),
                ToolCategory.MCP,
                server.getRisk() == null ? RiskLevel.MEDIUM : server.getRisk(),
                propertiesMap, required, config);
        registry.register(definition).toFuture().join();
        catalog.register(new McpToolExecutor(toolId, tool.name(), client));
        toolIdsByServer.computeIfAbsent(serverName, key -> new LinkedHashSet<>()).add(toolId);
        log.debug("Registered MCP tool {} -> {}", toolId, tool.name());
    }

    /**
     * Disconnects one server and removes every tool it registered, so uninstalling or re-syncing a
     * server never leaves stale tools behind.
     */
    public void unregisterServer(String serverName) {
        if (Texts.isBlank(serverName)) {
            return;
        }
        Set<String> toolIds = toolIdsByServer.remove(serverName);
        if (toolIds != null) {
            for (String toolId : toolIds) {
                try {
                    registry.unregister(toolId).toFuture().join();
                } catch (RuntimeException error) {
                    log.debug("Unregistering MCP tool {} failed: {}", toolId, error.toString());
                }
                catalog.unregister(toolId);
            }
        }
        McpSyncClient client = clients.remove(serverName);
        if (client != null) {
            try {
                client.close();
            } catch (RuntimeException error) {
                log.debug("Closing MCP client '{}' failed: {}", serverName, error.toString());
            }
        }
    }

    /** Names of servers that currently hold an open client (for diagnostics). */
    public java.util.Set<String> connectedServers() {
        return java.util.Set.copyOf(clients.keySet());
    }

    private McpSyncClient createClient(McpProperties.Server server) {
        String transportName = Texts.isBlank(server.getTransport()) ? "stdio"
                : server.getTransport().trim().toLowerCase(Locale.ROOT);
        McpClientTransport transport;
        switch (transportName) {
            case "stdio" -> {
                if (Texts.isBlank(server.getCommand())) {
                    throw new InvalidRequestException(
                            "MCP stdio server '" + server.getName() + "' requires a command");
                }
                ServerParameters parameters = ServerParameters.builder(server.getCommand())
                        .args(server.getArgs() == null ? List.of() : server.getArgs())
                        .env(server.getEnv() == null ? Map.of() : server.getEnv())
                        .build();
                transport = new StdioClientTransport(parameters, jsonMapper);
            }
            case "sse" -> {
                if (Texts.isBlank(server.getUrl())) {
                    throw new InvalidRequestException(
                            "MCP sse server '" + server.getName() + "' requires a url");
                }
                transport = HttpClientSseClientTransport.builder(server.getUrl())
                        .jsonMapper(jsonMapper)
                        .build();
            }
            case "http", "streamable-http", "streamable" -> {
                if (Texts.isBlank(server.getUrl())) {
                    throw new InvalidRequestException(
                            "MCP streamable-http server '" + server.getName() + "' requires a url");
                }
                transport = HttpClientStreamableHttpTransport.builder(server.getUrl())
                        .jsonMapper(jsonMapper)
                        .build();
            }
            default -> throw new InvalidRequestException("Unsupported MCP transport '" + transportName
                    + "' (supported: stdio, sse, http) for server " + server.getName());
        }
        Duration timeout = server.getRequestTimeout() == null ? Duration.ofSeconds(30)
                : server.getRequestTimeout();
        return McpClient.sync(transport).requestTimeout(timeout).build();
    }

    private static String sanitize(String toolName) {
        if (Texts.isBlank(toolName)) {
            return "tool";
        }
        return toolName.trim().replaceAll("[^A-Za-z0-9_.-]", "_");
    }
}
