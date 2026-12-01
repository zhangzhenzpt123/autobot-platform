package com.example.grokbot.tool.mcp;

import com.example.grokbot.common.util.JsonUtils;
import com.fasterxml.jackson.core.type.TypeReference;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Small JSON file store for user-installed MCP servers (no database required in demo mode).
 * Writes are atomic (temp file + move) so a crash never leaves a truncated catalog.
 */
@Component
public class McpServerStore {

    private static final Logger log = LoggerFactory.getLogger(McpServerStore.class);

    private final Path file;

    public McpServerStore(
            @Value("${grokbot.tool.mcp.install-file:./data/mcp-servers.json}") String file) {
        this.file = Paths.get(file).toAbsolutePath().normalize();
    }

    public synchronized List<InstalledMcpServer> load() {
        if (!Files.exists(file)) {
            return List.of();
        }
        try {
            byte[] bytes = Files.readAllBytes(file);
            if (bytes.length == 0) {
                return List.of();
            }
            List<InstalledMcpServer> servers = JsonUtils.mapper().readValue(bytes,
                    new TypeReference<List<InstalledMcpServer>>() {
                    });
            return servers == null ? List.of() : new ArrayList<>(servers);
        } catch (IOException | RuntimeException error) {
            log.warn("Unable to read MCP server catalog {}: {}", file, error.toString());
            return List.of();
        }
    }

    public synchronized void save(List<InstalledMcpServer> servers) {
        try {
            Path parent = file.getParent();
            if (parent != null) {
                Files.createDirectories(parent);
            }
            byte[] bytes = JsonUtils.mapper().writerWithDefaultPrettyPrinter()
                    .writeValueAsBytes(servers == null ? List.of() : servers);
            Path temp = file.resolveSibling(file.getFileName() + ".tmp");
            Files.write(temp, bytes);
            Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING,
                    StandardCopyOption.ATOMIC_MOVE);
        } catch (IOException error) {
            throw new IllegalStateException("Unable to persist MCP server catalog: "
                    + error.getMessage(), error);
        }
    }

    public Path file() {
        return file;
    }

    static String readText(Path path) throws IOException {
        return Files.readString(path, StandardCharsets.UTF_8);
    }
}
