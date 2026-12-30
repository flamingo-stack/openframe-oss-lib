package com.openframe.external.service;

import com.openframe.audit.AuditAspect;
import com.openframe.audit.AuditCall;
import com.openframe.audit.AuditExpressions;
import com.openframe.audit.AuditedMethodRunner;
import com.openframe.data.document.audit.AuditAction;
import com.openframe.data.document.ticket.TicketAttachment;
import com.openframe.external.service.TicketAttachmentDownloadService.DownloadUrl;
import com.openframe.graphql.relay.RelayIdCodec;
import com.openframe.security.authentication.AuthPrincipal;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.aop.aspectj.annotation.AspectJProxyFactory;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;

@ExtendWith(MockitoExtension.class)
class TicketAttachmentDownloadServiceAuditTest {

    private static final AuthPrincipal PRINCIPAL = AuthPrincipal.builder().id("user-1").build();

    @Mock
    private AuditedMethodRunner auditedMethodRunner;
    @InjectMocks
    private TicketAttachmentDownloadService service;
    @Captor
    private ArgumentCaptor<AuditCall> callCaptor;

    @Test
    void generateDownloadUrl_linkIssued_recordedAsTheTicketsAttachmentDownload() {
        AuditCall call = auditedCall();
        DownloadUrl issued = new DownloadUrl("https://storage.example/signed",
                TicketAttachment.builder().id("a-1").ticketId("t-1").fileName("receipt.pdf").build());

        assertThat(call.action()).isEqualTo(AuditAction.TICKET_ATTACHMENT_DOWNLOAD);
        assertThat(call.targetIdBeforeCall().get()).isEqualTo("t-1");
        assertThat(call.detailsOf().apply(issued))
                .containsEntry("attachmentIds", List.of("a-1"))
                .containsEntry("fileNames", List.of("receipt.pdf"))
                .hasSize(2);
    }

    @Test
    void generateDownloadUrl_refused_keepsTheAskedTicketAndFile() {
        AuditCall call = auditedCall();

        assertThat(call.targetIdBeforeCall().get()).isEqualTo("t-1");
        assertThat(call.detailsOf().apply(null)).containsEntry("attachmentIds", List.of("a-1"));
    }

    private AuditCall auditedCall() {
        AspectJProxyFactory proxyFactory = new AspectJProxyFactory(service);
        proxyFactory.addAspect(new AuditAspect(auditedMethodRunner, new AuditExpressions(new RelayIdCodec())));
        TicketAttachmentDownloadService audited = proxyFactory.getProxy();
        audited.generateDownloadUrl(PRINCIPAL, "t-1", "a-1");
        verify(auditedMethodRunner).run(callCaptor.capture(), any());
        return callCaptor.getValue();
    }
}
