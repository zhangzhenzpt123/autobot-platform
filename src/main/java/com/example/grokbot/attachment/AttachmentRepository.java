package com.example.grokbot.attachment;

import com.example.grokbot.common.persistence.Collections;
import com.example.grokbot.infrastructure.persistence.DocumentStore;
import java.util.Optional;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Mono;

/** Persistence adapter for attachments (bytes live in object storage). */
@Component
public class AttachmentRepository {

    private final DocumentStore documents;

    public AttachmentRepository(DocumentStore documents) {
        this.documents = documents;
    }

    public Mono<Attachment> save(Attachment attachment) {
        return documents.save(Collections.ATTACHMENTS, attachment.attachmentId(), attachment);
    }

    public Mono<Optional<Attachment>> findById(String attachmentId) {
        return documents.findById(Collections.ATTACHMENTS, attachmentId, Attachment.class);
    }
}
