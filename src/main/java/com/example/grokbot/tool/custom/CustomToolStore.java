package com.example.grokbot.tool.custom;

import com.example.grokbot.common.util.JsonUtils;
import com.fasterxml.jackson.core.type.TypeReference;
import java.io.IOException;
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

/** JSON file store for user-defined HTTP tools (atomic writes, no database needed). */
@Component
public class CustomToolStore {

    private static final Logger log = LoggerFactory.getLogger(CustomToolStore.class);

    private final Path file;

    public CustomToolStore(
            @Value("${grokbot.tool.custom.install-file:./data/custom-tools.json}") String file) {
        this.file = Paths.get(file).toAbsolutePath().normalize();
    }

    public synchronized List<CustomToolDefinition> load() {
        if (!Files.exists(file)) {
            return List.of();
        }
        try {
            byte[] bytes = Files.readAllBytes(file);
            if (bytes.length == 0) {
                return List.of();
            }
            List<CustomToolDefinition> tools = JsonUtils.mapper().readValue(bytes,
                    new TypeReference<List<CustomToolDefinition>>() {
                    });
            return tools == null ? List.of() : new ArrayList<>(tools);
        } catch (IOException | RuntimeException error) {
            log.warn("Unable to read custom tool catalog {}: {}", file, error.toString());
            return List.of();
        }
    }

    public synchronized void save(List<CustomToolDefinition> tools) {
        try {
            Path parent = file.getParent();
            if (parent != null) {
                Files.createDirectories(parent);
            }
            byte[] bytes = JsonUtils.mapper().writerWithDefaultPrettyPrinter()
                    .writeValueAsBytes(tools == null ? List.of() : tools);
            Path temp = file.resolveSibling(file.getFileName() + ".tmp");
            Files.write(temp, bytes);
            Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING,
                    StandardCopyOption.ATOMIC_MOVE);
        } catch (IOException error) {
            throw new IllegalStateException("Unable to persist custom tool catalog: "
                    + error.getMessage(), error);
        }
    }

    public Path file() {
        return file;
    }
}
