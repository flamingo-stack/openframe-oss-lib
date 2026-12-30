package com.openframe.external.service;

import com.openframe.api.exception.ticket.TicketNotFoundException;
import com.openframe.data.document.ticket.Ticket;
import com.openframe.data.document.ticket.TicketAttachment;
import com.openframe.data.service.GcsPresignedUrlService;
import com.openframe.external.exception.TicketAttachmentNotFoundException;
import com.openframe.external.service.TicketAttachmentDownloadService.DownloadUrl;
import com.openframe.security.authentication.AuthPrincipal;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class TicketAttachmentDownloadServiceTest {

    private static final AuthPrincipal PRINCIPAL = AuthPrincipal.builder().id("user-1").build();
    private static final String TICKET_ID = "t-1";
    private static final String ATTACHMENT_ID = "a-1";
    private static final String PATH = "attachments/t-1/receipt.html";
    private static final String SIGNED_URL = "https://storage.example/signed";

    @Mock
    private TicketReadService ticketReadService;
    @Mock
    private GcsPresignedUrlService gcsPresignedUrlService;

    private TicketAttachmentDownloadService service;

    @BeforeEach
    void setUp() {
        service = new TicketAttachmentDownloadService(ticketReadService, gcsPresignedUrlService);
        ReflectionTestUtils.setField(service, "presignedUrlExpirationMinutes", 7);
    }

    @Test
    void generateDownloadUrl_fileOfTheTicket_signedAsDownloadWithOriginalNameTypeAndLifetime() {
        // setup
        TicketAttachment attachment = attachment("text/html");
        when(ticketReadService.requireTicket(PRINCIPAL, TICKET_ID)).thenReturn(ticket());
        when(ticketReadService.requireAttachment(TICKET_ID, ATTACHMENT_ID)).thenReturn(attachment);
        when(gcsPresignedUrlService.generateDownloadUrl(PATH, Duration.ofMinutes(7), "receipt.html", "text/html"))
                .thenReturn(SIGNED_URL);

        // execution
        DownloadUrl result = service.generateDownloadUrl(PRINCIPAL, TICKET_ID, ATTACHMENT_ID);

        // verifications
        assertThat(result.url()).isEqualTo(SIGNED_URL);
        assertThat(result.attachment()).isSameAs(attachment);
        verifyNoMoreInteractions(gcsPresignedUrlService);
    }

    @Test
    void generateDownloadUrl_noStoredType_servedAsBinary() {
        // setup
        when(ticketReadService.requireTicket(PRINCIPAL, TICKET_ID)).thenReturn(ticket());
        when(ticketReadService.requireAttachment(TICKET_ID, ATTACHMENT_ID)).thenReturn(attachment(null));

        // execution
        service.generateDownloadUrl(PRINCIPAL, TICKET_ID, ATTACHMENT_ID);

        // verifications
        verify(gcsPresignedUrlService).generateDownloadUrl(PATH, Duration.ofMinutes(7), "receipt.html",
                "application/octet-stream");
    }

    @Test
    void generateDownloadUrl_ticketNotAccessible_ticketNotFoundAndNothingSigned() {
        // setup
        when(ticketReadService.requireTicket(PRINCIPAL, TICKET_ID)).thenThrow(new TicketNotFoundException(TICKET_ID));

        // execution / verifications
        assertThatThrownBy(() -> service.generateDownloadUrl(PRINCIPAL, TICKET_ID, ATTACHMENT_ID))
                .isInstanceOf(TicketNotFoundException.class);
        verifyNoMoreInteractions(ticketReadService);
        verifyNoInteractions(gcsPresignedUrlService);
    }

    @Test
    void generateDownloadUrl_fileNotOfTheTicket_attachmentNotFoundAndNothingSigned() {
        // setup
        when(ticketReadService.requireTicket(PRINCIPAL, TICKET_ID)).thenReturn(ticket());
        when(ticketReadService.requireAttachment(TICKET_ID, ATTACHMENT_ID))
                .thenThrow(new TicketAttachmentNotFoundException(ATTACHMENT_ID));

        // execution / verifications
        assertThatThrownBy(() -> service.generateDownloadUrl(PRINCIPAL, TICKET_ID, ATTACHMENT_ID))
                .isInstanceOf(TicketAttachmentNotFoundException.class);
        verifyNoInteractions(gcsPresignedUrlService);
    }

    @Test
    void lifetime_sameSettingAsTheApp_fifteenMinutesByDefault() throws Exception {
        Value lifetime = TicketAttachmentDownloadService.class.getDeclaredField("presignedUrlExpirationMinutes")
                .getAnnotation(Value.class);

        assertThat(lifetime.value()).isEqualTo("${openframe.tickets.presigned-url-expiration-minutes:15}");
    }

    private static Ticket ticket() {
        return Ticket.builder().id(TICKET_ID).build();
    }

    private static TicketAttachment attachment(String contentType) {
        return TicketAttachment.builder().id(ATTACHMENT_ID).ticketId(TICKET_ID).fileName("receipt.html")
                .contentType(contentType).storagePath(PATH).build();
    }
}
