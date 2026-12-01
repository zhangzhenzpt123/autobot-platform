package com.example.grokbot.interfaces.http;

import com.example.grokbot.common.error.InvalidRequestException;
import com.example.grokbot.common.security.TenantContext;
import com.example.grokbot.common.util.PageResult;
import com.example.grokbot.knowledge.KnowledgeBase;
import com.example.grokbot.knowledge.KnowledgeBaseService;
import com.example.grokbot.knowledge.KnowledgeDocument;
import java.util.Map;
import org.springframework.core.io.buffer.DataBufferLimitException;
import org.springframework.core.io.buffer.DataBufferUtils;
import org.springframework.http.MediaType;
import org.springframework.http.codec.multipart.FilePart;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Mono;

/** Knowledge base management + document upload (documents are parsed by the attachment module). */
@RestController
@RequestMapping("/v1/knowledge-bases")
public class KnowledgeBaseController {

    private final KnowledgeBaseService service;

    public KnowledgeBaseController(KnowledgeBaseService service) {
        this.service = service;
    }

    @GetMapping
    public Mono<PageResult<KnowledgeBase>> list() {
        return TenantContext.userId().flatMapMany(service::list)
                .collectList().map(PageResult::of);
    }

    @PostMapping
    public Mono<KnowledgeBase> create(@RequestBody Map<String, Object> body) {
        return TenantContext.userId().flatMap(userId -> service.create(userId,
                string(body, "name"), string(body, "description")));
    }

    @GetMapping("/{knowledgeBaseId}")
    public Mono<KnowledgeBase> get(@PathVariable String knowledgeBaseId) {
        return TenantContext.userId().flatMap(userId -> service.get(userId, knowledgeBaseId));
    }

    @DeleteMapping("/{knowledgeBaseId}")
    public Mono<Map<String, Object>> delete(@PathVariable String knowledgeBaseId) {
        return TenantContext.userId().flatMap(userId -> service.delete(userId, knowledgeBaseId)
                .thenReturn(Map.of("knowledgeBaseId", knowledgeBaseId, "deleted", true)));
    }

    @PostMapping(value = "/{knowledgeBaseId}/documents",
            consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public Mono<KnowledgeDocument> upload(@PathVariable String knowledgeBaseId,
            @RequestPart("file") FilePart file) {
        String filename = file.filename();
        String mimeType = file.headers().getContentType() == null
                ? null : file.headers().getContentType().toString();
        return DataBufferUtils.join(file.content(), 20 * 1024 * 1024)
                .onErrorMap(DataBufferLimitException.class,
                        error -> new InvalidRequestException(
                                "document exceeds the 20 MB limit"))
                .flatMap(buffer -> {
                    byte[] bytes = new byte[buffer.readableByteCount()];
                    buffer.read(bytes);
                    DataBufferUtils.release(buffer);
                    return TenantContext.userId().flatMap(userId -> service.addDocument(userId,
                            knowledgeBaseId, filename, mimeType, bytes));
                });
    }

    @GetMapping("/{knowledgeBaseId}/documents")
    public Mono<PageResult<KnowledgeDocument>> documents(@PathVariable String knowledgeBaseId) {
        return TenantContext.userId().flatMapMany(userId -> service.documents(userId,
                        knowledgeBaseId))
                .collectList().map(PageResult::of);
    }

    @DeleteMapping("/{knowledgeBaseId}/documents/{documentId}")
    public Mono<Map<String, Object>> removeDocument(@PathVariable String knowledgeBaseId,
            @PathVariable String documentId) {
        return TenantContext.userId().flatMap(userId -> service.removeDocument(userId,
                        knowledgeBaseId, documentId)
                .thenReturn(Map.of("documentId", documentId, "deleted", true)));
    }

    private static String string(Map<String, Object> body, String key) {
        Object value = body == null ? null : body.get(key);
        return value == null ? null : String.valueOf(value);
    }
}
