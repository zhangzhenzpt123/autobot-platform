package com.example.grokbot.tool.mcp;

import com.example.grokbot.common.enums.RiskLevel;
import com.example.grokbot.common.error.InvalidRequestException;
import com.example.grokbot.common.error.NotFoundException;
import com.example.grokbot.common.util.Ids;
import com.example.grokbot.common.util.Texts;
import jakarta.annotation.PostConstruct;
import java.net.URI;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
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
 * Runtime installation of third-party MCP servers.
 *
 * <p>Servers installed from the console/API are persisted to a small JSON catalog, connected on
 * install (and on startup when enabled), and their tools appear in the regular tool catalog where
 * the existing policy engine, approval flow and audit apply unchanged.
 *
 * <p>Security posture: SSE servers are allowed by default; stdio servers spawn a local process and
 * are therefore rejected unless {@code grokbot.tool.mcp.allow-stdio-install=true}. Installation is
 * intended for a trusted operator console, not for anonymous public traffic.
 */
@Service
public class McpServerService {

    private static final Logger log = LoggerFactory.getLogger(McpServerService.class);

    private static final int MAX_SERVERS = 20;

    private final McpServerStore store;
    private final McpToolSyncService syncService;
    private final McpProperties properties;
    private final Map<String, InstalledMcpServer> servers = new ConcurrentHashMap<>();

    public McpServerService(McpServerStore store, McpToolSyncService syncService,
            McpProperties properties) {
        this.store = store;
        this.syncService = syncService;
        this.properties = properties;
    }

    @PostConstruct
    void loadInstalled() {
        for (InstalledMcpServer server : store.load()) {
            if (!Texts.isBlank(server.id())) {
                servers.put(server.id(), server);
            }
        }
        if (!servers.isEmpty()) {
            log.info("Loaded {} user-installed MCP server(s) from {}", servers.size(),
                    store.file());
        }
    }

    @EventListener(ApplicationReadyEvent.class)
    public void syncInstalledOnStartup() {
        if (!properties.isUserInstallEnabled() || servers.isEmpty()) {
            return;
        }
        Flux.fromIterable(list())
                .filter(InstalledMcpServer::enabled)
                .concatMap(server -> sync(server.id()))
                .subscribe(server -> log.debug("MCP server '{}' ready with {} tool(s)",
                                server.name(), server.toolCount()),
                        error -> log.warn("MCP startup sync failed: {}", error.toString()));
    }

    public List<InstalledMcpServer> list() {
        return servers.values().stream()
                .sorted(Comparator.comparing(InstalledMcpServer::createdAt,
                        Comparator.nullsLast(Comparator.naturalOrder())))
                .toList();
    }

    /** Validate, persist and connect a new server. A failed connection is reported, not thrown. */
    public Mono<InstalledMcpServer> install(InstallCommand command) {
        return Mono.fromCallable(() -> validate(command))
                .flatMap(record -> {
                    servers.put(record.id(), record);
                    persist();
                    return sync(record.id());
                })
                .subscribeOn(Schedulers.boundedElastic());
    }

    /** Reconnect one server and refresh its tool registrations. */
    public Mono<InstalledMcpServer> sync(String id) {
        return Mono.defer(() -> {
            InstalledMcpServer current = servers.get(id);
            if (current == null) {
                return Mono.error(new NotFoundException("mcp server", id));
            }
            McpProperties.Server config = toServer(current);
            return syncService.syncServer(config)
                    .map(count -> update(id, "READY", count, null))
                    .onErrorResume(error -> {
                        String message = rootMessage(error);
                        log.warn("MCP server '{}' sync failed: {}", current.name(), message);
                        return Mono.just(update(id, "ERROR", 0, message));
                    });
        });
    }

    /** Disconnect the server, remove its tools and delete the catalog entry. */
    public Mono<Void> remove(String id) {
        return Mono.fromRunnable(() -> {
            InstalledMcpServer removed = servers.remove(id);
            if (removed == null) {
                throw new NotFoundException("mcp server", id);
            }
            syncService.unregisterServer(removed.name());
            persist();
        }).subscribeOn(Schedulers.boundedElastic()).then();
    }

    public InstalledMcpServer get(String id) {
        InstalledMcpServer server = servers.get(id);
        if (server == null) {
            throw new NotFoundException("mcp server", id);
        }
        return server;
    }

    // ------------------------------------------------------------------
    // Validation and persistence
    // ------------------------------------------------------------------

    private InstalledMcpServer validate(InstallCommand command) {
        if (!properties.isUserInstallEnabled()) {
            throw new InvalidRequestException(
                    "User MCP installation is disabled (grokbot.tool.mcp.user-install-enabled=false)");
        }
        if (command == null || Texts.isBlank(command.name())) {
            throw new InvalidRequestException("MCP server name is required");
        }
        String name = command.name().strip();
        if (name.length() > 64) {
            throw new InvalidRequestException("MCP server name must be at most 64 characters");
        }
        boolean duplicate = servers.values().stream()
                .anyMatch(existing -> existing.name().equalsIgnoreCase(name));
        if (duplicate) {
            throw new InvalidRequestException("An MCP server named '" + name
                    + "' is already installed");
        }
        if (servers.size() >= MAX_SERVERS) {
            throw new InvalidRequestException("At most " + MAX_SERVERS
                    + " MCP servers can be installed");
        }
        String transport = Texts.isBlank(command.transport()) ? "sse"
                : command.transport().strip().toLowerCase(Locale.ROOT);
        String url = Texts.isBlank(command.url()) ? null : command.url().strip();
        String commandText = Texts.isBlank(command.command()) ? null : command.command().strip();
        if ("streamable-http".equals(transport) || "streamable".equals(transport)) {
            transport = "http";
        }
        switch (transport) {
            case "sse", "http" -> {
                if (url == null) {
                    throw new InvalidRequestException(transport.toUpperCase(Locale.ROOT)
                            + " MCP server requires a url");
                }
                validateUrl(url);
            }
            case "stdio" -> {
                if (!properties.isAllowStdioInstall()) {
                    throw new InvalidRequestException("stdio MCP install is disabled: it spawns a "
                            + "local process. Set grokbot.tool.mcp.allow-stdio-install=true to "
                            + "allow it.");
                }
                if (commandText == null) {
                    throw new InvalidRequestException("stdio MCP server requires a command");
                }
            }
            default -> throw new InvalidRequestException("Unsupported MCP transport '" + transport
                    + "' (supported: sse, http, stdio)");
        }
        String now = Instant.now().toString();
        return new InstalledMcpServer(
                Ids.newId("mcp"),
                name,
                transport,
                url,
                commandText,
                command.args() == null ? List.of() : new ArrayList<>(command.args()),
                command.env() == null ? Map.of() : new LinkedHashMap<>(command.env()),
                parseRisk(command.risk()),
                command.enabled() == null || command.enabled(),
                "PENDING",
                0,
                null,
                now,
                now);
    }

    private static void validateUrl(String url) {
        try {
            URI uri = URI.create(url);
            String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
            if (!("http".equals(scheme) || "https".equals(scheme))) {
                throw new InvalidRequestException("MCP url must be http(s): " + url);
            }
            if (uri.getHost() == null) {
                throw new InvalidRequestException("MCP url must contain a host: " + url);
            }
        } catch (IllegalArgumentException error) {
            throw new InvalidRequestException("Invalid MCP url: " + url);
        }
    }

    private static RiskLevel parseRisk(String raw) {
        if (Texts.isBlank(raw)) {
            return RiskLevel.MEDIUM;
        }
        try {
            return RiskLevel.valueOf(raw.strip().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException error) {
            throw new InvalidRequestException("Unsupported risk level '" + raw
                    + "' (supported: LOW, MEDIUM, HIGH)");
        }
    }

    private InstalledMcpServer update(String id, String status, int toolCount, String error) {
        InstalledMcpServer current = servers.get(id);
        if (current == null) {
            throw new NotFoundException("mcp server", id);
        }
        InstalledMcpServer updated = new InstalledMcpServer(
                current.id(), current.name(), current.transport(), current.url(),
                current.command(), current.args(), current.env(), current.risk(),
                current.enabled(), status, toolCount, error, current.createdAt(),
                Instant.now().toString());
        servers.put(id, updated);
        persist();
        return updated;
    }

    private void persist() {
        store.save(list());
    }

    private McpProperties.Server toServer(InstalledMcpServer server) {
        McpProperties.Server config = new McpProperties.Server();
        config.setName(server.name());
        config.setTransport(server.transport());
        config.setUrl(server.url());
        config.setCommand(server.command());
        config.setArgs(server.args());
        config.setEnv(server.env());
        config.setRisk(server.risk() == null ? RiskLevel.MEDIUM : server.risk());
        config.setEnabled(server.enabled());
        return config;
    }

    private static String rootMessage(Throwable error) {
        Throwable current = error;
        while (current.getCause() != null && current.getCause() != current) {
            current = current.getCause();
        }
        String message = current.getMessage();
        return Texts.isBlank(message) ? current.getClass().getSimpleName()
                : Texts.truncate(message.strip(), 400);
    }

    /** Command accepted by the install API. */
    public record InstallCommand(String name, String transport, String url, String command,
            List<String> args, Map<String, String> env, String risk, Boolean enabled) {
    }
}
