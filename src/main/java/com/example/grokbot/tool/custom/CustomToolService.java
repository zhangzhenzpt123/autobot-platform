package com.example.grokbot.tool.custom;

import com.example.grokbot.common.enums.RiskLevel;
import com.example.grokbot.common.error.InvalidRequestException;
import com.example.grokbot.common.error.NotFoundException;
import com.example.grokbot.common.util.Ids;
import com.example.grokbot.common.util.Texts;
import com.example.grokbot.tool.ToolRegistry;
import com.example.grokbot.tool.config.ToolProperties;
import com.example.grokbot.tool.domain.ToolCategory;
import com.example.grokbot.tool.domain.ToolDefinition;
import com.example.grokbot.tool.executor.ToolExecutorCatalog;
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
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * Runtime management of user-defined HTTP tools.
 *
 * <p>Definitions are persisted, registered into the regular tool catalog (category CUSTOM) and
 * executed by {@link CustomHttpToolExecutor}. Because they are ordinary tools, PolicyEngine,
 * approvals, idempotency and audit apply unchanged. Templates support {@code {{argument}}}
 * placeholders in URL, headers and body.
 */
@Service
public class CustomToolService {

    private static final Logger log = LoggerFactory.getLogger(CustomToolService.class);

    private static final int MAX_TOOLS = 50;
    private static final int MAX_BODY = 100_000;
    private static final List<String> METHODS = List.of("GET", "POST", "PUT", "PATCH", "DELETE",
            "HEAD");
    private static final Pattern HEADER_NAME = Pattern.compile("[A-Za-z0-9-]+");

    private final CustomToolStore store;
    private final ToolRegistry registry;
    private final ToolExecutorCatalog catalog;
    private final ToolProperties toolProperties;
    private final Map<String, CustomToolDefinition> tools = new ConcurrentHashMap<>();

    public CustomToolService(CustomToolStore store, ToolRegistry registry,
            ToolExecutorCatalog catalog, ToolProperties toolProperties) {
        this.store = store;
        this.registry = registry;
        this.catalog = catalog;
        this.toolProperties = toolProperties;
    }

    @PostConstruct
    void loadInstalled() {
        for (CustomToolDefinition definition : store.load()) {
            if (Texts.isBlank(definition.id()) || Texts.isBlank(definition.toolId())) {
                continue;
            }
            tools.put(definition.id(), definition);
            if (definition.enabled()) {
                try {
                    register(definition);
                } catch (RuntimeException error) {
                    log.warn("Unable to register custom tool '{}': {}", definition.name(),
                            error.toString());
                }
            }
        }
        if (!tools.isEmpty()) {
            log.info("Loaded {} custom tool(s) from {}", tools.size(), store.file());
        }
    }

    public List<CustomToolDefinition> list() {
        return tools.values().stream()
                .sorted(Comparator.comparing(CustomToolDefinition::createdAt,
                        Comparator.nullsLast(Comparator.naturalOrder())))
                .toList();
    }

    public CustomToolDefinition install(InstallCommand command) {
        CustomToolDefinition definition = validate(command, null);
        tools.put(definition.id(), definition);
        persist();
        if (definition.enabled()) {
            register(definition);
        }
        return definition;
    }

    public CustomToolDefinition update(String id, InstallCommand command) {
        CustomToolDefinition current = get(id);
        CustomToolDefinition updated = validate(command, current);
        unregister(current.toolId());
        tools.put(id, updated);
        persist();
        if (updated.enabled()) {
            register(updated);
        }
        return updated;
    }

    public CustomToolDefinition setEnabled(String id, boolean enabled) {
        CustomToolDefinition current = get(id);
        CustomToolDefinition updated = new CustomToolDefinition(current.id(), current.toolId(),
                current.name(), current.description(), current.method(), current.url(),
                current.headers(), current.bodyTemplate(), current.inputSchema(), current.risk(),
                enabled, current.createdAt(), Instant.now().toString());
        unregister(current.toolId());
        tools.put(id, updated);
        persist();
        if (enabled) {
            register(updated);
        }
        return updated;
    }

    public void remove(String id) {
        CustomToolDefinition removed = tools.remove(id);
        if (removed == null) {
            throw new NotFoundException("custom tool", id);
        }
        unregister(removed.toolId());
        persist();
    }

    public CustomToolDefinition get(String id) {
        CustomToolDefinition definition = id == null ? null : tools.get(id);
        if (definition == null) {
            throw new NotFoundException("custom tool", id);
        }
        return definition;
    }

    // ------------------------------------------------------------------
    // Registration / validation
    // ------------------------------------------------------------------

    private void register(CustomToolDefinition definition) {
        ToolDefinition tool = new ToolDefinition(
                definition.toolId(),
                definition.name(),
                definition.description(),
                ToolCategory.CUSTOM,
                definition.risk(),
                definition.inputSchema(),
                Map.of(),
                List.of("tools:execute"),
                true,
                Map.of("custom", true, "method", definition.method(), "url", definition.url()),
                Instant.now(),
                Instant.now());
        registry.register(tool).toFuture().join();
        catalog.register(new CustomHttpToolExecutor(definition.toolId(), definition,
                toolProperties.getMaxOutputChars()));
    }

    private void unregister(String toolId) {
        try {
            registry.unregister(toolId).toFuture().join();
        } catch (RuntimeException error) {
            log.debug("Unregistering custom tool {} failed: {}", toolId, error.toString());
        }
        catalog.unregister(toolId);
    }

    private CustomToolDefinition validate(InstallCommand command, CustomToolDefinition existing) {
        if (command == null) {
            throw new InvalidRequestException("Custom tool request is required");
        }
        String name = Texts.isBlank(command.name())
                ? (existing == null ? null : existing.name()) : command.name().strip();
        if (Texts.isBlank(name)) {
            throw new InvalidRequestException("Custom tool name is required");
        }
        if (name.length() > 64) {
            throw new InvalidRequestException("Custom tool name must be at most 64 characters");
        }
        boolean duplicate = tools.values().stream()
                .anyMatch(tool -> !tool.id().equals(existing == null ? "" : existing.id())
                        && tool.name().equalsIgnoreCase(name));
        if (duplicate) {
            throw new InvalidRequestException("A custom tool named '" + name
                    + "' already exists");
        }
        if (existing == null && tools.size() >= MAX_TOOLS) {
            throw new InvalidRequestException("At most " + MAX_TOOLS
                    + " custom tools can be installed");
        }
        String method = Texts.isBlank(command.method()) ? "GET"
                : command.method().strip().toUpperCase(Locale.ROOT);
        if (!METHODS.contains(method)) {
            throw new InvalidRequestException("Unsupported HTTP method '" + method
                    + "' (supported: " + String.join(", ", METHODS) + ")");
        }
        String url = Texts.isBlank(command.url()) ? null : command.url().strip();
        if (url == null) {
            throw new InvalidRequestException("Custom tool url is required");
        }
        validateUrlTemplate(url);
        Map<String, String> headers = new LinkedHashMap<>();
        if (command.headers() != null) {
            if (command.headers().size() > 20) {
                throw new InvalidRequestException("At most 20 headers are supported");
            }
            for (Map.Entry<String, String> header : command.headers().entrySet()) {
                String key = header.getKey() == null ? "" : header.getKey().strip();
                if (!HEADER_NAME.matcher(key).matches()) {
                    throw new InvalidRequestException("Invalid header name: " + key);
                }
                String value = header.getValue() == null ? "" : header.getValue();
                if (value.contains("\r") || value.contains("\n")) {
                    throw new InvalidRequestException("Header values must not contain newlines: "
                            + key);
                }
                headers.put(key, value);
            }
        }
        String body = command.bodyTemplate();
        if (body != null && body.length() > MAX_BODY) {
            throw new InvalidRequestException("Request body template is too large (max "
                    + MAX_BODY + " characters)");
        }
        Map<String, Object> schema = command.inputSchema();
        if (schema == null || schema.isEmpty()) {
            schema = Map.of("type", "object", "properties", Map.of(), "required", List.of());
        } else if (!"object".equals(String.valueOf(schema.get("type")))) {
            throw new InvalidRequestException("inputSchema.type must be 'object'");
        }
        RiskLevel risk = parseRisk(command.risk());
        String now = Instant.now().toString();
        String id = existing == null ? Ids.newId("ctool") : existing.id();
        String toolId = existing == null ? "custom." + Texts.slug(name) : existing.toolId();
        return new CustomToolDefinition(id, toolId, name,
                command.description() == null ? "" : command.description().strip(),
                method, url, headers, body, Map.copyOf(schema), risk,
                command.enabled() == null ? (existing == null || existing.enabled())
                        : command.enabled(),
                existing == null ? now : existing.createdAt(), now);
    }

    private static void validateUrlTemplate(String url) {
        String probe = url.replaceAll("\\{\\{[^}]+}}", "placeholder");
        try {
            URI uri = URI.create(probe);
            String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
            if (!("http".equals(scheme) || "https".equals(scheme)) || uri.getHost() == null) {
                throw new InvalidRequestException("Custom tool url must be http(s): " + url);
            }
        } catch (IllegalArgumentException error) {
            throw new InvalidRequestException("Invalid custom tool url: " + url);
        }
    }

    private static RiskLevel parseRisk(String raw) {
        if (Texts.isBlank(raw)) {
            return RiskLevel.HIGH;
        }
        try {
            return RiskLevel.valueOf(raw.strip().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException error) {
            throw new InvalidRequestException("Unsupported risk level '" + raw
                    + "' (supported: LOW, MEDIUM, HIGH)");
        }
    }

    private void persist() {
        store.save(list());
    }

    /** Command accepted by the custom tool API. */
    public record InstallCommand(String name, String description, String method, String url,
            Map<String, String> headers, String bodyTemplate, Map<String, Object> inputSchema,
            String risk, Boolean enabled) {
    }
}
