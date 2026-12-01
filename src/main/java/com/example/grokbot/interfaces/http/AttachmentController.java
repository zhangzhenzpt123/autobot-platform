package com.example.grokbot.interfaces.http;

import com.example.grokbot.attachment.AttachmentService;
import com.example.grokbot.attachment.AttachmentView;
import com.example.grokbot.attachment.AttachmentConversionService;
import com.example.grokbot.common.error.InvalidRequestException;
import com.example.grokbot.common.security.TenantContext;
import com.example.grokbot.deliverable.DeliverableResult;
import com.example.grokbot.interfaces.http.dto.CreateAttachmentDeliverableRequest;
import java.nio.charset.StandardCharsets;
import org.springframework.core.io.buffer.DataBufferLimitException;
import org.springframework.core.io.buffer.DataBufferUtils;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.codec.multipart.FilePart;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Mono;

/** Attachment upload, local parsing, download and conversion API. */
@RestController
@RequestMapping("/v1/attachments")
public class AttachmentController {

    private final AttachmentService attachments;
    private final AttachmentConversionService conversion;

    public AttachmentController(AttachmentService attachments,
            AttachmentConversionService conversion) {
        this.attachments = attachments;
        this.conversion = conversion;
    }

    @PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public Mono<AttachmentView> upload(@RequestPart("file") FilePart file) {
        String filename = file.filename();
        String mimeType = file.headers().getContentType() == null
                ? null : file.headers().getContentType().toString();
        return DataBufferUtils.join(file.content(), 20 * 1024 * 1024)
                .onErrorMap(DataBufferLimitException.class,
                        error -> new InvalidRequestException(
                                "attachment exceeds the 20 MB limit"))
                .flatMap(buffer -> {
                    byte[] bytes = new byte[buffer.readableByteCount()];
                    buffer.read(bytes);
                    DataBufferUtils.release(buffer);
                    return TenantContext.userId().flatMap(userId ->
                            attachments.upload(userId, filename, mimeType, bytes)
                                    .flatMap(attachment -> attachments.view(userId,
                                            attachment.attachmentId())));
                });
    }

    @GetMapping("/{attachmentId}")
    public Mono<AttachmentView> get(@PathVariable String attachmentId) {
        return TenantContext.userId().flatMap(userId -> attachments.view(userId, attachmentId));
    }

    @GetMapping("/{attachmentId}/content")
    public Mono<ResponseEntity<byte[]>> content(@PathVariable String attachmentId) {
        return TenantContext.userId()
                .flatMap(userId -> attachments.get(userId, attachmentId)
                        .flatMap(attachment -> attachments.download(userId, attachmentId)
                                .map(bytes -> ResponseEntity.ok()
                                        .contentType(mediaType(attachment.mimeType()))
                                        // Force download even for HTML/SVG uploads: serving them
                                        // inline on the application origin would be stored XSS.
                                        .header(HttpHeaders.CONTENT_DISPOSITION,
                                                ContentDisposition.attachment()
                                                        .filename(attachment.name(),
                                                                StandardCharsets.UTF_8)
                                                        .build().toString())
                                        .header("X-Content-Type-Options", "nosniff")
                                        .body(bytes))));
    }

    private static MediaType mediaType(String mimeType) {
        if (mimeType == null || mimeType.isBlank()) {
            return MediaType.APPLICATION_OCTET_STREAM;
        }
        try {
            return MediaType.parseMediaType(mimeType);
        } catch (RuntimeException error) {
            return MediaType.APPLICATION_OCTET_STREAM;
        }
    }

    @PostMapping("/{attachmentId}/deliverables")
    public Mono<DeliverableResult> toDeliverable(@PathVariable String attachmentId,
            @RequestBody(required = false) CreateAttachmentDeliverableRequest request) {
        String format = request == null ? null : request.format();
        String title = request == null ? null : request.title();
        return TenantContext.userId().flatMap(userId ->
                conversion.toDeliverable(userId, attachmentId, format, title));
    }
}
