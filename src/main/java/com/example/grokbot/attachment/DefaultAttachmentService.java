package com.example.grokbot.attachment;

import com.example.grokbot.artifact.storage.ObjectStorage;
import com.example.grokbot.common.error.InvalidRequestException;
import com.example.grokbot.common.error.NotFoundException;
import com.example.grokbot.common.util.Ids;
import com.example.grokbot.common.util.Texts;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

/** Default attachment lifecycle: validate, parse locally, persist bytes and extracted text. */
@Service
public class DefaultAttachmentService implements AttachmentService {

    private static final long MAX_SIZE = 20L * 1024 * 1024;
    private static final int MAX_CONTEXT_CHARS = 16000;

    private final AttachmentRepository repository;
    private final AttachmentParser parser;
    private final ObjectStorage storage;
    private final Clock clock;

    public DefaultAttachmentService(AttachmentRepository repository, AttachmentParser parser,
            ObjectStorage storage, Clock clock) {
        this.repository = repository;
        this.parser = parser;
        this.storage = storage;
        this.clock = clock;
    }

    @Override
    public Mono<Attachment> upload(String userId, String name, String mimeType, byte[] content) {
        return Mono.defer(() -> {
            if (Texts.isBlank(userId)) {
                return Mono.error(new InvalidRequestException("userId is required"));
            }
            if (content == null || content.length == 0) {
                return Mono.error(new InvalidRequestException("attachment content is empty"));
            }
            if (content.length > MAX_SIZE) {
                return Mono.error(new InvalidRequestException(
                        "attachment exceeds the 20 MB limit"));
            }
            String safeName = Texts.isBlank(name) ? "attachment" : sanitize(name);
            String mime = Texts.isBlank(mimeType) ? guessMime(safeName) : mimeType;
            AttachmentParser.Parsed parsed = parser.parse(safeName, mime, content);
            String attachmentId = Ids.newId("att");
            String key = "attachments/" + userId + "/" + attachmentId + "/" + safeName;
            Map<String, Object> metadata = new LinkedHashMap<>(parsed.metadata());
            metadata.put("parsed", true);
            Attachment attachment = new Attachment(attachmentId, userId, safeName, mime,
                    content.length, parsed.kind(), key, parsed.summary(), parsed.text(),
                    metadata, Instant.now(clock));
            return storage.put(key, content, mime)
                    .then(repository.save(attachment));
        });
    }

    @Override
    public Mono<Attachment> get(String userId, String attachmentId) {
        return repository.findById(attachmentId)
                .filter(Optional::isPresent)
                .map(Optional::get)
                .filter(attachment -> attachment.userId().equals(userId))
                .switchIfEmpty(Mono.error(new NotFoundException("attachment", attachmentId)));
    }

    @Override
    public Mono<byte[]> download(String userId, String attachmentId) {
        return get(userId, attachmentId)
                .flatMap(attachment -> storage.get(attachment.storageKey()));
    }

    @Override
    public Mono<AttachmentView> view(String userId, String attachmentId) {
        return get(userId, attachmentId).map(attachment -> new AttachmentView(
                attachment.attachmentId(), attachment.userId(), attachment.name(),
                attachment.mimeType(), attachment.sizeBytes(), attachment.kind(),
                attachment.summary(), Texts.truncate(attachment.text(), 800),
                attachment.text().length(), attachment.metadata(), attachment.createdAt(),
                "/v1/attachments/" + attachment.attachmentId() + "/content"));
    }

    @Override
    public Mono<AttachmentContext> contextFor(String userId, List<String> attachmentIds) {
        if (attachmentIds == null || attachmentIds.isEmpty()) {
            return Mono.just(new AttachmentContext("", List.of(), List.of(), List.of()));
        }
        return Flux.fromIterable(attachmentIds)
                .concatMap(id -> get(userId, id))
                .collectList()
                .map(attachments -> {
                    StringBuilder context = new StringBuilder();
                    List<String> ids = new ArrayList<>();
                    List<String> names = new ArrayList<>();
                    List<String> images = new ArrayList<>();
                    context.append("## 用户上传的附件（已解析）\n");
                    for (Attachment attachment : attachments) {
                        ids.add(attachment.attachmentId());
                        names.add(attachment.name());
                        if ("image".equals(attachment.kind())) {
                            images.add(attachment.name());
                        }
                        context.append("\n### ").append(attachment.name())
                                .append("（").append(attachment.mimeType()).append("，")
                                .append(attachment.kind()).append("，")
                                .append(attachment.sizeBytes()).append(" bytes）\n");
                        if (!attachment.text().isBlank()) {
                            context.append(attachment.text());
                        } else {
                            context.append(attachment.summary());
                        }
                        context.append('\n');
                    }
                    return new AttachmentContext(
                            Texts.truncate(context.toString(), MAX_CONTEXT_CHARS),
                            List.copyOf(ids), List.copyOf(names), List.copyOf(images));
                });
    }

    private static String sanitize(String name) {
        String value = name.replace('\\', '/');
        int slash = value.lastIndexOf('/');
        if (slash >= 0) {
            value = value.substring(slash + 1);
        }
        return value.replaceAll("[^A-Za-z0-9._\\u4e00-\\u9fa5-]", "_");
    }

    private static String guessMime(String name) {
        String lower = name.toLowerCase(Locale.ROOT);
        if (lower.endsWith(".md") || lower.endsWith(".markdown")) return "text/markdown";
        if (lower.endsWith(".html") || lower.endsWith(".htm")) return "text/html";
        if (lower.endsWith(".json")) return "application/json";
        if (lower.endsWith(".csv")) return "text/csv";
        if (lower.endsWith(".xml")) return "application/xml";
        if (lower.endsWith(".docx")) return "application/vnd.openxmlformats-officedocument.wordprocessingml.document";
        if (lower.endsWith(".xlsx")) return "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet";
        if (lower.endsWith(".pptx")) return "application/vnd.openxmlformats-officedocument.presentationml.presentation";
        if (lower.endsWith(".pdf")) return "application/pdf";
        if (lower.endsWith(".png")) return "image/png";
        if (lower.endsWith(".jpg") || lower.endsWith(".jpeg")) return "image/jpeg";
        if (lower.endsWith(".gif")) return "image/gif";
        if (lower.endsWith(".webp")) return "image/webp";
        if (lower.endsWith(".txt") || lower.endsWith(".log")) return "text/plain";
        return "application/octet-stream";
    }
}
