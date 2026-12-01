package com.example.grokbot.attachment;

import com.example.grokbot.artifact.ArtifactService;
import com.example.grokbot.artifact.domain.Artifact;
import com.example.grokbot.common.error.InvalidRequestException;
import com.example.grokbot.common.util.Texts;
import com.example.grokbot.deliverable.DeliverableFormat;
import com.example.grokbot.deliverable.DeliverableRequest;
import com.example.grokbot.deliverable.DeliverableResult;
import com.example.grokbot.deliverable.DeliverableService;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Mono;

/** Converts an uploaded attachment into a first-class deliverable artifact. */
@Service
public class AttachmentConversionService {

    private final AttachmentService attachments;
    private final PosParser posParser;
    private final DeliverableService deliverables;
    private final ArtifactService artifacts;

    public AttachmentConversionService(AttachmentService attachments, PosParser posParser,
            DeliverableService deliverables, ArtifactService artifacts) {
        this.attachments = attachments;
        this.posParser = posParser;
        this.deliverables = deliverables;
        this.artifacts = artifacts;
    }

    public Mono<DeliverableResult> toDeliverable(String userId, String attachmentId,
            String formatId, String title) {
        return attachments.get(userId, attachmentId).flatMap(attachment -> {
            DeliverableFormat target = resolveTarget(formatId, attachment);
            String effectiveTitle = effectiveTitle(title, attachment);
            Mono<Prepared> prepared;
            if ("pos".equals(attachment.kind())) {
                prepared = attachments.download(userId, attachmentId).map(bytes -> {
                    PosParser.PosDocument document = posParser.parse(attachment.name(), bytes);
                    String content = posParser.render(document, target.id());
                    Map<String, Object> metadata = new LinkedHashMap<>(document.metadata());
                    metadata.put("posTitle", document.title());
                    return new Prepared(content, metadata);
                });
            } else if ("image".equals(attachment.kind())) {
                if (target != DeliverableFormat.HTML && target != DeliverableFormat.MARKDOWN) {
                    return Mono.error(new InvalidRequestException(
                            "Image attachments can only be converted to HTML or Markdown"));
                }
                prepared = attachments.download(userId, attachmentId).map(bytes -> {
                    String base64 = Base64.getEncoder().encodeToString(bytes);
                    String content = target == DeliverableFormat.HTML
                            ? "<!DOCTYPE html><html><head><meta charset=\"utf-8\"><title>"
                                + escape(effectiveTitle) + "</title></head><body><h1>"
                                + escape(effectiveTitle) + "</h1><p>"
                                + escape(attachment.summary()) + "</p><img src=\"data:"
                                + escape(attachment.mimeType()) + ";base64," + base64
                                + "\" alt=\"" + escape(attachment.name())
                                + "\" style=\"max-width:100%;border-radius:12px\"></body></html>"
                            : "# " + effectiveTitle + "\n\n> " + attachment.summary()
                                + "\n\n![" + attachment.name() + "](data:"
                                + attachment.mimeType() + ";base64," + base64 + ")";
                    return new Prepared(content, Map.of());
                });
            } else {
                if (Texts.isBlank(attachment.text())) {
                    return Mono.error(new InvalidRequestException(
                            "Attachment has no extractable text and cannot be converted"));
                }
                prepared = Mono.just(prepareText(attachment, target, effectiveTitle));
            }
            return prepared.flatMap(value -> {
                Map<String, Object> metadata = new LinkedHashMap<>(value.metadata());
                metadata.put("sourceAttachmentId", attachment.attachmentId());
                metadata.put("sourceAttachmentName", attachment.name());
                metadata.put("convertedFromAttachment", true);
                metadata.put("deliverableFormat", target.id());
                metadata.put("title", effectiveTitle);
                if ("pos".equals(attachment.kind())) {
                    // POS rendering is already a complete target document; persist it verbatim so
                    // a long mind-map outline is not truncated by the template generator.
                    byte[] bytes = value.content().getBytes(StandardCharsets.UTF_8);
                    ArtifactService.ArtifactCreateCommand command =
                            new ArtifactService.ArtifactCreateCommand(userId, null, null, null,
                                    Texts.slug(effectiveTitle) + "." + target.extension(),
                                    target.mimeType(), target.artifactType(), bytes, metadata);
                    return artifacts.create(command).map(artifact -> toResult(artifact, target,
                            effectiveTitle));
                }
                DeliverableRequest request = new DeliverableRequest(userId, null, null, target,
                        effectiveTitle, null, value.content(), metadata);
                return deliverables.generate(request);
            });
        });
    }

    private DeliverableFormat resolveTarget(String formatId, Attachment attachment) {
        DeliverableFormat target = DeliverableFormat.fromNullable(formatId);
        if (target != null) {
            return target;
        }
        Object suggested = attachment.metadata().get("suggestedFormat");
        DeliverableFormat fromSuggestion = suggested == null ? null
                : DeliverableFormat.fromNullable(String.valueOf(suggested));
        return fromSuggestion == null ? DeliverableFormat.MARKDOWN : fromSuggestion;
    }

    private Prepared prepareText(Attachment attachment, DeliverableFormat target, String title) {
        String text = attachment.text();
        String converted = switch (target) {
            case MARKDOWN -> "# " + title + "\n\n" + text;
            case HTML -> "<!DOCTYPE html><html><head><meta charset=\"utf-8\"><title>"
                    + escape(title) + "</title></head><body><h1>" + escape(title)
                    + "</h1><pre style=\"white-space:pre-wrap;font-family:ui-monospace,monospace\">"
                    + escape(text) + "</pre></body></html>";
            default -> text;
        };
        return new Prepared(converted, Map.of());
    }

    private DeliverableResult toResult(Artifact artifact, DeliverableFormat format, String title) {
        return new DeliverableResult(artifact.artifactId(), artifact.userId(), artifact.botId(),
                artifact.taskId(), format.id(), format.label(), artifact.name(),
                artifact.mimeType(), artifact.sizeBytes(), title,
                "/v1/artifacts/" + artifact.artifactId() + "/content", artifact.createdAt());
    }

    private String effectiveTitle(String title, Attachment attachment) {
        return Texts.isBlank(title) ? attachment.name().replaceAll("\\.[^.]+$", "")
                : title.strip();
    }

    private String escape(String value) {
        return value == null ? "" : value.replace("&", "&amp;").replace("<", "&lt;")
                .replace(">", "&gt;").replace("\"", "&quot;");
    }

    private record Prepared(String content, Map<String, Object> metadata) {
    }
}
