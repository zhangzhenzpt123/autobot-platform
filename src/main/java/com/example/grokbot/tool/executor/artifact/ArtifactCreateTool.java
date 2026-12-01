package com.example.grokbot.tool.executor.artifact;

import com.example.grokbot.artifact.ArtifactService;
import com.example.grokbot.artifact.domain.Artifact;
import com.example.grokbot.common.enums.ArtifactType;
import com.example.grokbot.common.enums.RiskLevel;
import com.example.grokbot.tool.ToolExecutor;
import com.example.grokbot.tool.domain.ToolCategory;
import com.example.grokbot.tool.domain.ToolDefinition;
import com.example.grokbot.tool.domain.ToolExecutionContext;
import com.example.grokbot.tool.domain.ToolExecutionResult;
import com.example.grokbot.tool.executor.Args;
import com.example.grokbot.tool.executor.ToolDefinitionProvider;
import com.example.grokbot.tool.executor.ToolDefinitions;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;

/** Persists a work product through the artifact service (LOW risk: internal storage). */
@Component
public class ArtifactCreateTool implements ToolExecutor, ToolDefinitionProvider {

    public static final String TOOL_ID = "artifact.create";

    private final ObjectProvider<ArtifactService> artifactService;

    public ArtifactCreateTool(ObjectProvider<ArtifactService> artifactService) {
        this.artifactService = artifactService;
    }

    @Override
    public String toolId() {
        return TOOL_ID;
    }

    @Override
    public ToolDefinition definition() {
        return ToolDefinitions.of(TOOL_ID, "Create artifact",
                "Persist a document/report/data artifact and return its artifact id.",
                ToolCategory.ARTIFACT, RiskLevel.LOW,
                Map.of(
                        "name", ToolDefinitions.property("string", "Artifact file name"),
                        "content", ToolDefinitions.property("string", "UTF-8 content"),
                        "base64Content", ToolDefinitions.property("string", "Base64 encoded content"),
                        "mimeType", ToolDefinitions.property("string", "MIME type", "text/plain"),
                        "type", ToolDefinitions.property("string", "ArtifactType name", "DOCUMENT"),
                        "metadata", ToolDefinitions.property("object", "Optional metadata")),
                List.of("name"), Map.of());
    }

    @Override
    public Mono<ToolExecutionResult> execute(ToolExecutionContext context, Map<String, Object> arguments) {
        return Mono.defer(() -> {
            ArtifactService service = artifactService.getIfAvailable();
            if (service == null) {
                return Mono.just(ToolExecutionResult.failure("Artifact service is not available"));
            }
            if (context == null || context.userId() == null || context.userId().isBlank()) {
                return Mono.just(ToolExecutionResult.failure("Tenant (userId) is required"));
            }
            String name = Args.requireString(arguments, "name");
            byte[] content = Args.bytes(arguments);
            ArtifactService.ArtifactCreateCommand command = new ArtifactService.ArtifactCreateCommand(
                    context.userId(), context.botId(), context.taskId(), context.runId(), name,
                    Args.string(arguments, "mimeType", "text/plain"),
                    parseType(Args.string(arguments, "type", "DOCUMENT")), content,
                    Args.map(arguments, "metadata"));
            return service.create(command)
                    .subscribeOn(Schedulers.boundedElastic())
                    .map(this::toResult);
        }).onErrorResume(error -> Mono.just(ToolExecutionResult.failure(
                error.getMessage() == null ? error.getClass().getSimpleName() : error.getMessage())));
    }

    private ToolExecutionResult toResult(Artifact artifact) {
        Map<String, Object> output = new LinkedHashMap<>();
        output.put("artifactId", artifact.artifactId());
        output.put("name", artifact.name());
        output.put("mimeType", artifact.mimeType());
        output.put("type", artifact.type() == null ? null : artifact.type().name());
        output.put("sizeBytes", artifact.sizeBytes());
        output.put("version", artifact.version());
        return new ToolExecutionResult(true, output, null, List.of(artifact.artifactId()),
                Map.of("artifactId", artifact.artifactId()), 0);
    }

    private static ArtifactType parseType(String value) {
        try {
            return ArtifactType.valueOf(value.trim().toUpperCase(Locale.ROOT));
        } catch (RuntimeException error) {
            return ArtifactType.OTHER;
        }
    }
}
