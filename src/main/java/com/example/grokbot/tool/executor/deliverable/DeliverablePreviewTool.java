package com.example.grokbot.tool.executor.deliverable;

import com.example.grokbot.artifact.ArtifactService;
import com.example.grokbot.artifact.domain.Artifact;
import com.example.grokbot.common.enums.RiskLevel;
import com.example.grokbot.common.util.Texts;
import com.example.grokbot.tool.ToolExecutor;
import com.example.grokbot.tool.domain.ToolCategory;
import com.example.grokbot.tool.domain.ToolDefinition;
import com.example.grokbot.tool.domain.ToolExecutionContext;
import com.example.grokbot.tool.domain.ToolExecutionResult;
import com.example.grokbot.tool.executor.Args;
import com.example.grokbot.tool.executor.ToolDefinitionProvider;
import com.example.grokbot.tool.executor.ToolDefinitions;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;

/**
 * Local, in-process MCP-style tool: validates and previews HTML / Markdown / draw.io / Excalidraw
 * deliverables without calling any external viewer or service.
 */
@Component
public class DeliverablePreviewTool implements ToolExecutor, ToolDefinitionProvider {

    public static final String TOOL_ID = "deliverable.preview";

    private final ObjectProvider<ArtifactService> artifactServices;

    public DeliverablePreviewTool(ObjectProvider<ArtifactService> artifactServices) {
        this.artifactServices = artifactServices;
    }

    @Override
    public String toolId() {
        return TOOL_ID;
    }

    @Override
    public ToolDefinition definition() {
        return ToolDefinitions.of(TOOL_ID, "Preview deliverable (local MCP)",
                "Validate and locally preview an HTML/Markdown/draw.io/Excalidraw deliverable. "
                        + "Pass artifactId or inline content; returns format, validity, title and "
                        + "structure details without any external viewer.",
                ToolCategory.MCP, RiskLevel.LOW,
                Map.of(
                        "artifactId", ToolDefinitions.property("string", "Existing artifact id"),
                        "content", ToolDefinitions.property("string", "Inline UTF-8 content"),
                        "format", ToolDefinitions.property("string", "html|markdown|drawio|excalidraw")),
                List.of(), Map.of("local", true, "transport", "in-process"));
    }

    @Override
    public Mono<ToolExecutionResult> execute(ToolExecutionContext context, Map<String, Object> arguments) {
        return Mono.defer(() -> {
            ArtifactService artifacts = artifactServices.getIfAvailable();
            if (artifacts == null || context == null || Texts.isBlank(context.userId())) {
                return Mono.just(ToolExecutionResult.failure("Artifact service and tenant are required"));
            }
            String artifactId = Args.string(arguments, "artifactId", "");
            String inline = Args.string(arguments, "content", "");
            if (!artifactId.isBlank()) {
                return artifacts.get(context.userId(), artifactId)
                        .flatMap(artifact -> artifacts.download(context.userId(), artifactId)
                                .map(bytes -> inspect(artifact, new String(bytes, StandardCharsets.UTF_8),
                                        Args.string(arguments, "format", ""))))
                        .onErrorResume(error -> Mono.just(ToolExecutionResult.failure(
                                "Unable to load artifact: " + message(error))));
            }
            if (inline.isBlank()) {
                return Mono.just(ToolExecutionResult.failure(
                        "artifactId or content is required"));
            }
            return Mono.just(inspect(null, inline, Args.string(arguments, "format", "")));
        }).subscribeOn(Schedulers.boundedElastic());
    }

    private ToolExecutionResult inspect(Artifact artifact, String content, String explicitFormat) {
        String format = !Texts.isBlank(explicitFormat) ? explicitFormat
                : artifact == null ? "unknown" : DeliverableFormatSupport.detectFormat(artifact);
        DeliverableFormatSupport.Preview preview = DeliverableFormatSupport.inspect(format, content);
        Map<String, Object> output = new LinkedHashMap<>();
        output.put("format", preview.format());
        output.put("valid", preview.valid());
        output.put("message", preview.message());
        output.put("title", preview.title());
        output.put("summary", preview.summary());
        output.put("details", preview.details());
        output.put("artifactId", artifact == null ? null : artifact.artifactId());
        output.put("name", artifact == null ? null : artifact.name());
        output.put("version", artifact == null ? null : artifact.version());
        output.put("previewMode", "local");
        return new ToolExecutionResult(preview.valid(), output,
                preview.valid() ? null : preview.message(), List.of(),
                Map.of("format", preview.format(), "local", true), 0);
    }

    private String message(Throwable error) {
        return error.getMessage() == null ? error.getClass().getSimpleName() : error.getMessage();
    }
}
