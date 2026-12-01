package com.example.grokbot.attachment;

import java.util.List;
import reactor.core.publisher.Mono;

/** Upload, parse and load attachments as AI context. */
public interface AttachmentService {

    Mono<Attachment> upload(String userId, String name, String mimeType, byte[] content);

    Mono<Attachment> get(String userId, String attachmentId);

    Mono<byte[]> download(String userId, String attachmentId);

    Mono<AttachmentView> view(String userId, String attachmentId);

    Mono<AttachmentContext> contextFor(String userId, List<String> attachmentIds);

    record AttachmentContext(String text, List<String> attachmentIds, List<String> names,
            List<String> imageNames) {
    }
}
