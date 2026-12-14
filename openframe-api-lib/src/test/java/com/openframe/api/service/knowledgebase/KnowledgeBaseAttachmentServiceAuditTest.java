package com.openframe.api.service.knowledgebase;

import com.openframe.api.service.ApiAudit;
import com.openframe.api.service.ApiAudit.AttachmentResult;
import com.openframe.data.document.knowledgebase.KnowledgeBaseItemAttachment;
import com.openframe.data.repository.knowledgebase.KnowledgeBaseItemAttachmentRepository;
import com.openframe.data.service.GcsPresignedUrlService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.Optional;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class KnowledgeBaseAttachmentServiceAuditTest {

    @Mock private KnowledgeBaseItemAttachmentRepository attachmentRepository;
    @Mock private GcsPresignedUrlService gcsPresignedUrlService;
    @Mock private ApiAudit apiAudit;
    @Captor private ArgumentCaptor<Supplier<AttachmentResult<String>>> workCaptor;
    @InjectMocks private KnowledgeBaseAttachmentService service;

    @Test
    void generateDownloadUrl_attachmentFound_eventTargetsItsArticleAndNamesTheFile() {
        KnowledgeBaseItemAttachment attachment = attachment();

        service.generateDownloadUrl("x1", () -> attachment);

        verify(apiAudit).downloadKbAttachment(eq("x1"), workCaptor.capture());
        assertThat(workCaptor.getValue().get().attachment()).isSameAs(attachment);
    }

    @Test
    void deleteAttachment_attachmentNotFound_failedEventKeepsTheAskedId() {
        when(attachmentRepository.findById("x1")).thenReturn(Optional.empty());

        service.deleteAttachment("x1", () -> service.getAttachment("x1"));

        verify(apiAudit).deleteKbAttachment(eq("x1"), workCaptor.capture());
        assertThatThrownBy(workCaptor.getValue()::get)
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Attachment not found: x1");
    }

    private static KnowledgeBaseItemAttachment attachment() {
        return KnowledgeBaseItemAttachment.builder()
                .id("x1")
                .itemId("article-1")
                .fileName("manual.pdf")
                .storagePath("kb-attachments/article-1/manual.pdf")
                .build();
    }
}
