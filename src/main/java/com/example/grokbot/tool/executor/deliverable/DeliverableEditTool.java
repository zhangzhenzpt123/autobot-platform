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
 * Local, in-process MCP-style tool: edits a text deliverable (full content or find/replace) and
 * persists it as a new version of the same artifact. The edit is validated before it is saved.
 */
@Component
public class DeliverableEditTool implements ToolExecutor, ToolDefinitionProvider {

    public static final String TOOL_ID = "deliverable.edit";

    private final ObjectProvider<ArtifactService> artifactServices;

    public DeliverableEditTool(ObjectProvider<ArtifactService> artifactServices) {
        this.artifactServices = artifactServices;
    }

    @Override
    public String toolId() {
        return TOOL_ID;
    }

    @Override
    public ToolDefinition definition() {
        return ToolDefinitions.of(TOOL_ID, "Edit deliverable (local MCP)",
                "Locally edit an HTML/Markdown/draw.io/Excalidraw artifact as a new version. "
                        + "Provide content to replace the whole document, or find/replace for a "
                        + "targeted edit. Invalid markup/JSON is rejected before saving.",
                ToolCategory.MCP, RiskLevel.LOW,
                Map.of(
                        "artifactId", ToolDefinitions.property("string", "Artifact id to edit"),
                        "content", ToolDefinitions.property("string", "Replacement UTF-8 content"),
                        "find", ToolDefinitions.property("string", "Text to find"),
                        "replace", ToolDefinitions.property("string", "Replacement text"),
                        "note", ToolDefinitions.property("string", "Version note")),
                List.of("artifactId"), Map.of("local", true, "transport", "in-process"));
    }

    @Override
    public Mono<ToolExecutionResult> execute(ToolExecutionContext context, Map<String, Object> arguments) {
        return Mono.defer(() -> {
            ArtifactService artifacts = artifactServices.getIfAvailable();
            if (artifacts == null || context == null || Texts.isBlank(context.userId())) {
                return Mono.just(ToolExecutionResult.failure("Artifact service and tenant are required"));
            }
            String artifactId = Args.string(arguments, "artifactId", "");
            if (artifactId.isBlank()) {
                return Mono.just(ToolExecutionResult.failure("artifactId is required"));
            }
            String content = Args.string(arguments, "content", "");
            String find = Args.string(arguments, "find", "");
            String replace = Args.string(arguments, "replace", "");
            String note = Args.string(arguments, "note", "local MCP edit");
            return artifacts.get(context.userId(), artifactId)
                    .flatMap(artifact -> {
                        if (!DeliverableFormatSupport.isTextMime(artifact.mimeType())) {
                            return Mono.just(ToolExecutionResult.failure(
                                    "Only text deliverables can be edited: " + artifact.mimeType()));
                        }
                        return artifacts.download(context.userId(), artifactId)
                                .map(bytes -> new String(bytes, StandardCharsets.UTF_8))
                                .flatMap(original -> {
                                    String updated;
                                    if (!content.isBlank()) {
                                        updated = content;
                                    } else if (!find.isBlank()) {
                                        if (!original.contains(find)) {
                                            return Mono.just(ToolExecutionResult.failure(
                                                    "find text was not found in " + artifactId));
                                        }
                                        updated = original.replace(find, replace);
                                    } else {
                                        return Mono.just(ToolExecutionResult.failure(
                                                "content or find is required"));
                                    }
                                    String format = DeliverableFormatSupport.detectFormat(artifact);
                                    DeliverableFormatSupport.Preview preview =
                                            DeliverableFormatSupport.inspect(format, updated);
                                    if (!preview.valid()) {
                                        return Mono.just(ToolExecutionResult.failure(
                                                "Edit rejected: " + preview.message()));
                                    }
                                    Map<String, Object> metadata = new LinkedHashMap<>();
                                    metadata.put("editedBy", "local-mcp-tool");
                                    metadata.put("editNote", note);
                                    metadata.put("deliverableFormat", preview.format());
                                    byte[] bytes = updated.getBytes(StandardCharsets.UTF_8);
                                    return artifacts.newVersion(context.userId(), artifactId, bytes,
                                                    metadata)
                                            .map(saved -> result(saved, preview));
                                });
                    })
                    .onErrorResume(error -> Mono.just(ToolExecutionResult.failure(
                            "Unable to edit artifact: "
                                    + (error.getMessage() == null
                                            ? error.getClass().getSimpleName() : error.getMessage()))));
        }).subscribeOn(Schedulers.boundedElastic());
    }

    private ToolExecutionResult result(Artifact artifact, DeliverableFormatSupport.Preview preview) {
        Map<String, Object> output = new LinkedHashMap<>();
        output.put("artifactId", artifact.artifactId());
        output.put("version", artifact.version());
        output.put("name", artifact.name());
        output.put("format", preview.format());
        output.put("valid", preview.valid());
        output.put("title", preview.title());
        output.put("summary", preview.summary());
        output.put("details", preview.details());
        output.put("previewMode", "local");
        return new ToolExecutionResult(true, output, null, List.of(artifact.artifactId()),
                Map.of("artifactId", artifact.artifactId(), "version", artifact.version(),
                        "local", true), 0);
    }
}
