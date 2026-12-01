package com.example.grokbot.deliverable.conversion;

import com.example.grokbot.artifact.ArtifactService;
import com.example.grokbot.artifact.domain.Artifact;
import com.example.grokbot.common.error.InvalidRequestException;
import com.example.grokbot.common.util.Texts;
import com.example.grokbot.deliverable.DeliverableFormat;
import com.example.grokbot.deliverable.DeliverableResult;
import com.example.grokbot.deliverable.generator.PptxMarkdownReader;
import com.example.grokbot.deliverable.generator.PptxRenderer;
import com.example.grokbot.tool.executor.deliverable.DeliverableFormatSupport;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;

/**
 * Default conversion service: load the source artifact, invoke the local converter and persist the
 * new artifact.
 *
 * <p>Text deliverables go through {@link DeliverableConversionEngine}. PowerPoint is binary and is
 * handled here: Markdown is rendered to a real 16:9 .pptx with {@link PptxRenderer}, while an
 * existing .pptx is read back to a Markdown deck outline with {@link PptxMarkdownReader}.
 */
@Service
public class DefaultArtifactConversionService implements ArtifactConversionService {



    private final ArtifactService artifacts;
    private final DeliverableConversionEngine engine;

    public DefaultArtifactConversionService(ArtifactService artifacts,
            DeliverableConversionEngine engine) {
        this.artifacts = artifacts;
        this.engine = engine;
    }

    @Override
    public Mono<ConversionTargets> targets(String userId, String artifactId) {
        return artifacts.get(userId, artifactId).map(source -> {
            String sourceFormat = sourceFormat(source);
            List<ConversionTargets.Target> targets = engine.targets(sourceFormat).stream()
                    .map(format -> new ConversionTargets.Target(format, formatLabel(format)))
                    .toList();
            return new ConversionTargets(sourceFormat, targets);
        });
    }

    @Override
    public Mono<DeliverableResult> convert(String userId, String artifactId,
            String targetFormat, String title) {
        String target = normalizeTarget(targetFormat);
        return artifacts.get(userId, artifactId)
                .flatMap(source -> {
                    String sourceFormat = sourceFormat(source);
                    if (!engine.supports(sourceFormat, target)) {
                        return Mono.error(new InvalidRequestException(
                                "Unsupported conversion from " + sourceFormat + " to " + target
                                        + "; supported targets: " + engine.targets(sourceFormat)));
                    }
                    return artifacts.download(userId, artifactId)
                            .flatMap(bytes -> {
                                if ("pptx".equals(sourceFormat)) {
                                    return pptxToMarkdown(source, userId, bytes, target, title);
                                }
                                if ("pptx".equals(target)) {
                                    return markdownToPptx(source, userId, sourceFormat, bytes, title);
                                }
                                if (!DeliverableFormatSupport.isTextMime(source.mimeType())) {
                                    return Mono.error(new InvalidRequestException(
                                            "Source artifact is not a text deliverable: "
                                                    + source.mimeType()));
                                }
                                return textConversion(source, userId, sourceFormat, target,
                                        new String(bytes, StandardCharsets.UTF_8), title);
                            });
                });
    }

    // ------------------------------------------------------------------
    // Text conversions (Markdown <-> mind map, Mermaid, HTML)
    // ------------------------------------------------------------------

    private Mono<DeliverableResult> textConversion(Artifact source, String userId,
            String sourceFormat, String target, String content, String title) {
        return Mono.fromCallable(() -> {
            String effectiveTitle = effectiveTitle(source, content, title);
            DeliverableConversionEngine.Converted converted = engine.convert(sourceFormat, target,
                    content, effectiveTitle);
            DeliverableFormat format = DeliverableFormat.fromNullable(converted.targetFormat());
            if (format == null) {
                throw new InvalidRequestException(
                        "Unknown target format: " + converted.targetFormat());
            }
            DeliverableFormatSupport.Preview preview = DeliverableFormatSupport.inspect(
                    format.id(), converted.content());
            if (!preview.valid()) {
                throw new InvalidRequestException(
                        "Converter produced invalid " + format.id() + ": " + preview.message());
            }
            Map<String, Object> metadata = conversionMetadata(source, format, converted.title());
            ArtifactService.ArtifactCreateCommand command =
                    new ArtifactService.ArtifactCreateCommand(userId, null, null, null,
                            Texts.slug(converted.title()) + "." + format.extension(),
                            format.mimeType(), format.artifactType(),
                            converted.content().getBytes(StandardCharsets.UTF_8), metadata);
            return command;
        }).subscribeOn(Schedulers.boundedElastic())
                .flatMap(artifacts::create)
                .map(this::toResult);
    }

    // ------------------------------------------------------------------
    // Markdown -> PPTX
    // ------------------------------------------------------------------

    private Mono<DeliverableResult> markdownToPptx(Artifact source, String userId,
            String sourceFormat, byte[] bytes, String title) {
        if (!"markdown".equals(sourceFormat)) {
            return Mono.error(new InvalidRequestException(
                    "Only Markdown can be converted to PowerPoint, source is " + sourceFormat));
        }
        return Mono.fromCallable(() -> {
            String markdown = new String(bytes, StandardCharsets.UTF_8);
            if (markdown.isBlank()) {
                throw new InvalidRequestException("Source Markdown is empty");
            }
            String effectiveTitle = effectiveTitle(source, markdown, title);
            DeckPlan plan = planDeck(markdown, effectiveTitle);
            PptxRenderer.Rendered rendered = PptxRenderer.render(plan.title(), plan.subtitle(),
                    deckMarkdown(plan), plan.sections(), null);
            if (rendered.bytes().length < 1000) {
                throw new InvalidRequestException("PPTX renderer returned an empty deck");
            }
            Map<String, Object> metadata = conversionMetadata(source, DeliverableFormat.PPTX,
                    plan.title());
            metadata.put("generator", "conversion");
            metadata.put("slideCount", rendered.slideCount());
            metadata.put("slides", rendered.slides());
            metadata.put("outline", rendered.outline());
            return new ArtifactService.ArtifactCreateCommand(userId, null, null, null,
                    Texts.slug(plan.title()) + ".pptx", DeliverableFormat.PPTX.mimeType(),
                    DeliverableFormat.PPTX.artifactType(), rendered.bytes(), metadata);
        }).subscribeOn(Schedulers.boundedElastic())
                .flatMap(artifacts::create)
                .map(this::toResult);
    }

    private record DeckPlan(String title, String subtitle,
            List<PptxRenderer.SectionInput> sections) {
    }

    /** Build a clean Gamma-style deck outline so the renderer never re-parses template noise. */
    private String deckMarkdown(DeckPlan plan) {
        StringBuilder markdown = new StringBuilder("# ").append(plan.title()).append('\n');
        String subtitle = plan.subtitle().isBlank() ? "Markdown 转 PPT · AutoBot" : plan.subtitle();
        markdown.append("> ").append(subtitle).append('\n');
        for (PptxRenderer.SectionInput section : plan.sections()) {
            markdown.append("\n---\n\n## ").append(section.heading()).append('\n');
            for (String bullet : section.bullets()) {
                markdown.append("- ").append(bullet).append('\n');
            }
            if (!section.paragraph().isBlank()) {
                markdown.append("\n> ").append(section.paragraph()).append('\n');
            }
        }
        return markdown.toString();
    }

    /** Parse a Markdown document into the slide deck model used by the PPT renderer. */
    private DeckPlan planDeck(String markdown, String fallbackTitle) {
        String title = "";
        String subtitle = "";
        String heading = null;
        List<String> bullets = new ArrayList<>();
        StringBuilder notes = new StringBuilder();
        StringBuilder paragraph = new StringBuilder();
        List<PptxRenderer.SectionInput> sections = new ArrayList<>();
        boolean inCode = false;
        for (String raw : markdown.replace("\r\n", "\n").split("\n", -1)) {
            String line = raw.strip();
            if (line.startsWith("```") || line.startsWith("~~~")) {
                inCode = !inCode;
                continue;
            }
            if (inCode || line.isBlank()) {
                continue;
            }
            if (line.matches("^-{3,}$")) {
                continue;
            }
            if (line.matches("^#{1,6}\\s+.*")) {
                String headingText = line.replaceFirst("^#{1,6}\\s+", "").strip();
                if (title.isBlank()) {
                    title = headingText;
                    continue;
                }
                flushSection(sections, heading, bullets, notes, paragraph);
                heading = headingText;
                bullets = new ArrayList<>();
                notes = new StringBuilder();
                paragraph = new StringBuilder();
                continue;
            }
            if (line.matches("^[-*+]\\s+.*")) {
                bullets.add(line.replaceFirst("^[-*+]\\s+", "").strip());
                continue;
            }
            if (line.matches("^\\d+[.)]\\s+.*")) {
                bullets.add(line.replaceFirst("^\\d+[.)]\\s+", "").strip());
                continue;
            }
            if (line.startsWith(">")) {
                String note = line.replaceFirst("^>+\\s*", "").strip();
                if (heading == null && bullets.isEmpty() && paragraph.isEmpty()) {
                    subtitle = subtitle.isBlank() ? note : subtitle + " " + note;
                } else {
                    notes.append(note).append(' ');
                }
                continue;
            }
            paragraph.append(line).append(' ');
        }
        flushSection(sections, heading, bullets, notes, paragraph);
        if (sections.isEmpty()) {
            List<String> overview = new ArrayList<>();
            for (String sentence : markdown.replaceAll("(?m)^.{0,3}#+.*$", "")
                    .split("[。！？!?；;\\n]")) {
                if (!sentence.isBlank()) {
                    overview.add(Texts.truncate(sentence.strip(), 120));
                }
                if (overview.size() >= 6) {
                    break;
                }
            }
            sections.add(new PptxRenderer.SectionInput("内容概览", overview, ""));
        }
        if (title.isBlank()) {
            title = Texts.isBlank(fallbackTitle) ? "Markdown 演示文稿" : fallbackTitle;
        }
        return new DeckPlan(Texts.truncate(title, 80), Texts.truncate(subtitle, 160),
                List.copyOf(sections));
    }

    private void flushSection(List<PptxRenderer.SectionInput> sections, String heading,
            List<String> bullets, StringBuilder notes, StringBuilder paragraph) {
        if (heading == null && bullets.isEmpty() && notes.toString().isBlank()
                && paragraph.toString().isBlank()) {
            return;
        }
        String name = heading == null || heading.isBlank() ? "内容概览" : heading;
        List<String> limitedBullets = new ArrayList<>(bullets.stream().limit(6).toList());
        String body = paragraph.toString().strip();
        if (limitedBullets.isEmpty() && !body.isBlank()) {
            for (String sentence : body.split("[。！？!?；;]")) {
                if (limitedBullets.size() >= 6) {
                    break;
                }
                if (!sentence.isBlank()) {
                    limitedBullets.add(Texts.truncate(sentence.strip(), 120));
                }
            }
        }
        sections.add(new PptxRenderer.SectionInput(name, limitedBullets,
                notes.toString().strip()));
    }

    // ------------------------------------------------------------------
    // PPTX -> Markdown
    // ------------------------------------------------------------------

    private Mono<DeliverableResult> pptxToMarkdown(Artifact source, String userId, byte[] bytes,
            String target, String title) {
        if (!"markdown".equals(target)) {
            return Mono.error(new InvalidRequestException(
                    "PowerPoint can only be converted to Markdown, requested " + target));
        }
        return Mono.fromCallable(() -> {
            if (bytes == null || bytes.length < 4 || bytes[0] != 0x50 || bytes[1] != 0x4b) {
                throw new InvalidRequestException("Source artifact is not a valid PPTX file");
            }
            String markdown = PptxMarkdownReader.toMarkdown(bytes);
            if (markdown.isBlank()) {
                throw new InvalidRequestException("PPTX contains no readable text");
            }
            String effectiveTitle = Texts.isBlank(title)
                    ? metadataText(source, "title", Texts.slug(source.name()))
                    : title.strip();
            if (!effectiveTitle.isBlank() && !markdown.startsWith("# ")
                    && !markdown.contains("\n# ")) {
                markdown = "# " + effectiveTitle + "\n\n" + markdown;
            }
            Map<String, Object> metadata = conversionMetadata(source, DeliverableFormat.MARKDOWN,
                    effectiveTitle);
            metadata.put("generator", "conversion");
            Object slideCount = source.metadata() == null ? null
                    : source.metadata().get("slideCount");
            if (slideCount != null) {
                metadata.put("slideCount", slideCount);
            }
            return new ArtifactService.ArtifactCreateCommand(userId, null, null, null,
                    Texts.slug(effectiveTitle) + ".md", DeliverableFormat.MARKDOWN.mimeType(),
                    DeliverableFormat.MARKDOWN.artifactType(),
                    markdown.getBytes(StandardCharsets.UTF_8), metadata);
        }).subscribeOn(Schedulers.boundedElastic())
                .flatMap(artifacts::create)
                .map(this::toResult);
    }

    // ------------------------------------------------------------------
    // Helpers
    // ------------------------------------------------------------------

    private String effectiveTitle(Artifact source, String content, String title) {
        if (!Texts.isBlank(title)) {
            return title.strip();
        }
        String existing = metadataText(source, "title", "");
        if (!existing.isBlank()) {
            return existing;
        }
        for (String line : content.split("\n")) {
            String value = line.strip();
            if (value.startsWith("# ")) {
                return value.substring(2).strip();
            }
        }
        return Texts.slug(source.name());
    }

    private Map<String, Object> conversionMetadata(Artifact source, DeliverableFormat format,
            String title) {
        Map<String, Object> metadata = new LinkedHashMap<>();
        metadata.put("deliverableFormat", format.id());
        metadata.put("title", Texts.isBlank(title) ? source.name() : title);
        metadata.put("generator", "conversion");
        metadata.put("convertedFromArtifactId", source.artifactId());
        metadata.put("convertedFromFormat", sourceFormat(source));
        return metadata;
    }

    private String normalizeTarget(String targetFormat) {
        if (Texts.isBlank(targetFormat)) {
            throw new InvalidRequestException("targetFormat is required");
        }
        DeliverableFormat format = DeliverableFormat.fromNullable(targetFormat);
        if (format == null) {
            throw new InvalidRequestException("Unknown target format: " + targetFormat);
        }
        return format.id();
    }

    private String sourceFormat(Artifact artifact) {
        return DeliverableFormatSupport.detectFormat(artifact);
    }

    private String metadataText(Artifact artifact, String key, String fallback) {
        if (artifact.metadata() == null) {
            return fallback;
        }
        Object value = artifact.metadata().get(key);
        return value == null || String.valueOf(value).isBlank()
                ? fallback : String.valueOf(value);
    }

    private DeliverableResult toResult(Artifact artifact) {
        String formatId = String.valueOf(artifact.metadata()
                .getOrDefault("deliverableFormat", "other"));
        DeliverableFormat format = DeliverableFormat.fromNullable(formatId);
        return new DeliverableResult(artifact.artifactId(), artifact.userId(), artifact.botId(),
                artifact.taskId(), formatId,
                format == null ? formatId : format.label(), artifact.name(),
                artifact.mimeType(), artifact.sizeBytes(),
                String.valueOf(artifact.metadata().getOrDefault("title", artifact.name())),
                "/v1/artifacts/" + artifact.artifactId() + "/content", artifact.createdAt());
    }

    private String formatLabel(String format) {
        DeliverableFormat value = DeliverableFormat.fromNullable(format);
        return value == null ? format : value.label();
    }
}
