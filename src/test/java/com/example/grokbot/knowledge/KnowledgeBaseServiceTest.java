package com.example.grokbot.knowledge;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.example.grokbot.attachment.Attachment;
import com.example.grokbot.attachment.AttachmentService;
import com.example.grokbot.infrastructure.config.AutoBotProperties;
import com.example.grokbot.infrastructure.persistence.InMemoryDocumentStore;
import java.time.Clock;
import java.time.Instant;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import reactor.core.publisher.Mono;

class KnowledgeBaseServiceTest {

    private AttachmentService attachments;
    private KnowledgeBaseService service;

    @BeforeEach
    void setUp() {
        attachments = mock(AttachmentService.class);
        when(attachments.upload(eq("u1"), anyString(), any(), any())).thenReturn(
                Mono.just(new Attachment("att1", "u1", "guide.md", "text/markdown", 12, "text",
                        "attachments/u1/att1/guide.md", "产品指南", "hello knowledge",
                        Map.of(), Instant.now())));
        service = new KnowledgeBaseService(new InMemoryDocumentStore(), attachments,
                Clock.systemUTC());
    }

    @Test
    void createsKnowledgeBaseAndLinksDocuments() {
        KnowledgeBase base = service.create("u1", "产品文档", "内部知识").block();
        assertThat(base).isNotNull();

        KnowledgeDocument doc = service.addDocument("u1", base.knowledgeBaseId(), "guide.md",
                "text/markdown", "hello".getBytes()).block();
        assertThat(doc).isNotNull();
        assertThat(doc.attachmentId()).isEqualTo("att1");

        assertThat(service.attachmentIds("u1", base.knowledgeBaseId()).block())
                .containsExactly("att1");
        assertThat(service.documents("u1", base.knowledgeBaseId()).collectList().block())
                .hasSize(1);
        assertThat(service.get("u1", base.knowledgeBaseId()).block().documentCount()).isEqualTo(1);
    }

    @Test
    void listsDeletesAndIsolatesByUser() {
        KnowledgeBase base = service.create("u1", "知识库", "").block();
        assertThat(service.list("u1").collectList().block()).hasSize(1);
        assertThat(service.list("u2").collectList().block()).isEmpty();

        service.delete("u1", base.knowledgeBaseId()).block();
        assertThat(service.list("u1").collectList().block()).isEmpty();
    }
}
