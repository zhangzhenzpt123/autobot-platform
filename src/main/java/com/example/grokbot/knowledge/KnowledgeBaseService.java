package com.example.grokbot.knowledge;

import com.example.grokbot.attachment.Attachment;
import com.example.grokbot.attachment.AttachmentService;
import com.example.grokbot.common.error.InvalidRequestException;
import com.example.grokbot.common.error.NotFoundException;
import com.example.grokbot.common.persistence.Collections;
import com.example.grokbot.common.util.Ids;
import com.example.grokbot.common.util.Texts;
import com.example.grokbot.infrastructure.persistence.DocumentStore;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;

/**
 * Knowledge bases are named collections of parsed documents. Documents reuse the attachment
 * pipeline (parsing + object storage); when a chat request targets a knowledge base, its document
 * attachments are added to the turn, so the existing AgentContextAssembler injects them with the
 * normal token budget instead of inventing a second retrieval path.
 */
@Service
public class KnowledgeBaseService {

    private static final int MAX_DOCUMENTS = 200;

    private final DocumentStore documents;
    private final AttachmentService attachments;
    private final Clock clock;

    public KnowledgeBaseService(DocumentStore documents, AttachmentService attachments,
            Clock clock) {
        this.documents = documents;
        this.attachments = attachments;
        this.clock = clock;
    }

    public Mono<KnowledgeBase> create(String userId, String name, String description) {
        return Mono.defer(() -> {
            if (Texts.isBlank(name)) {
                return Mono.error(new InvalidRequestException("Knowledge base name is required"));
            }
            String safeName = name.strip();
            if (safeName.length() > 80) {
                return Mono.error(new InvalidRequestException(
                        "Knowledge base name must be at most 80 characters"));
            }
            Instant now = Instant.now(clock);
            KnowledgeBase base = new KnowledgeBase(Ids.newId("kb"), userId, safeName,
                    description == null ? "" : description.strip(), 0, now, now);
            return documents.save(Collections.KNOWLEDGE_BASES, base.knowledgeBaseId(), base);
        }).subscribeOn(Schedulers.boundedElastic());
    }

    public Flux<KnowledgeBase> list(String userId) {
        return documents.find(Collections.KNOWLEDGE_BASES, Map.of("userId", userId),
                Map.of("createdAt", -1), 100, 0, KnowledgeBase.class);
    }

    public Mono<KnowledgeBase> get(String userId, String knowledgeBaseId) {
        return documents.findById(Collections.KNOWLEDGE_BASES, knowledgeBaseId, KnowledgeBase.class)
                .flatMap(optional -> optional
                        .filter(base -> base.userId().equals(userId))
                        .map(Mono::just)
                        .orElseGet(() -> Mono.error(
                                new NotFoundException("knowledge base", knowledgeBaseId))));
    }

    public Mono<Void> delete(String userId, String knowledgeBaseId) {
        return get(userId, knowledgeBaseId)
                .flatMap(base -> documents.delete(Collections.KNOWLEDGE_DOCUMENTS,
                                Map.of("knowledgeBaseId", knowledgeBaseId, "userId", userId))
                        .then(documents.delete(Collections.KNOWLEDGE_BASES,
                                Map.of("knowledgeBaseId", knowledgeBaseId, "userId", userId)))
                        .then())
                .subscribeOn(Schedulers.boundedElastic());
    }

    public Mono<KnowledgeDocument> addDocument(String userId, String knowledgeBaseId, String name,
            String mimeType, byte[] content) {
        return get(userId, knowledgeBaseId)
                .flatMap(base -> documents.count(Collections.KNOWLEDGE_DOCUMENTS,
                                Map.of("knowledgeBaseId", knowledgeBaseId, "userId", userId))
                        .flatMap(count -> {
                            if (count >= MAX_DOCUMENTS) {
                                return Mono.error(new InvalidRequestException(
                                        "A knowledge base can hold at most " + MAX_DOCUMENTS
                                                + " documents"));
                            }
                            return attachments.upload(userId, name, mimeType, content);
                        })
                        .flatMap(attachment -> saveDocument(base, attachment))
                        .flatMap(document -> refreshCount(base).thenReturn(document)))
                .subscribeOn(Schedulers.boundedElastic());
    }

    public Flux<KnowledgeDocument> documents(String userId, String knowledgeBaseId) {
        return get(userId, knowledgeBaseId)
                .flatMapMany(base -> documents.find(Collections.KNOWLEDGE_DOCUMENTS,
                        Map.of("knowledgeBaseId", knowledgeBaseId, "userId", userId),
                        Map.of("createdAt", 1), MAX_DOCUMENTS, 0, KnowledgeDocument.class));
    }

    public Mono<Void> removeDocument(String userId, String knowledgeBaseId, String documentId) {
        return get(userId, knowledgeBaseId)
                .flatMap(base -> documents.findById(Collections.KNOWLEDGE_DOCUMENTS, documentId,
                                KnowledgeDocument.class)
                        .map(Optional::orElseThrow)
                        .filter(document -> document.knowledgeBaseId().equals(knowledgeBaseId)
                                && document.userId().equals(userId))
                        .switchIfEmpty(Mono.error(new NotFoundException("knowledge document",
                                documentId)))
                        .flatMap(document -> documents.delete(Collections.KNOWLEDGE_DOCUMENTS,
                                Map.of("documentId", documentId, "userId", userId)))
                        .then(refreshCount(base)))
                .then()
                .subscribeOn(Schedulers.boundedElastic());
    }

    /** Attachment ids of every document, used to inject the knowledge base into a chat turn. */
    public Mono<List<String>> attachmentIds(String userId, String knowledgeBaseId) {
        if (Texts.isBlank(knowledgeBaseId)) {
            return Mono.just(List.of());
        }
        return documents(userId, knowledgeBaseId)
                .map(KnowledgeDocument::attachmentId)
                .collectList()
                .map(ids -> {
                    List<String> unique = new ArrayList<>();
                    for (String id : ids) {
                        if (id != null && !id.isBlank() && !unique.contains(id)) {
                            unique.add(id);
                        }
                    }
                    return List.copyOf(unique);
                });
    }

    private Mono<KnowledgeDocument> saveDocument(KnowledgeBase base, Attachment attachment) {
        KnowledgeDocument document = new KnowledgeDocument(Ids.newId("kdoc"),
                base.knowledgeBaseId(), base.userId(), attachment.attachmentId(),
                attachment.name(), attachment.kind(), attachment.summary(),
                attachment.text() == null ? 0 : attachment.text().length(),
                Instant.now(clock));
        return documents.save(Collections.KNOWLEDGE_DOCUMENTS, document.documentId(), document);
    }

    private Mono<Void> refreshCount(KnowledgeBase base) {
        return documents.count(Collections.KNOWLEDGE_DOCUMENTS,
                        Map.of("knowledgeBaseId", base.knowledgeBaseId(), "userId", base.userId()))
                .flatMap(count -> {
                    KnowledgeBase updated = new KnowledgeBase(base.knowledgeBaseId(), base.userId(),
                            base.name(), base.description(), count.intValue(), base.createdAt(),
                            Instant.now(clock));
                    return documents.save(Collections.KNOWLEDGE_BASES,
                            updated.knowledgeBaseId(), updated);
                })
                .then();
    }
}
