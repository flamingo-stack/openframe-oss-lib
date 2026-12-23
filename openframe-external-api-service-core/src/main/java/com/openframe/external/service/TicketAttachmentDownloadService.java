package com.openframe.external.service;

import com.openframe.audit.AuditDetail;
import com.openframe.audit.Audited;
import com.openframe.data.document.ticket.TicketAttachment;
import com.openframe.data.service.GcsPresignedUrlService;
import com.openframe.security.authentication.AuthPrincipal;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.time.Duration;

import static com.openframe.data.document.audit.AuditAction.TICKET_ATTACHMENT_DOWNLOAD;
import static com.openframe.data.document.audit.AuditDetailKey.ATTACHMENT_IDS;
import static com.openframe.data.document.audit.AuditDetailKey.FILE_NAMES;
import static org.springframework.http.MediaType.APPLICATION_OCTET_STREAM_VALUE;
import static org.springframework.util.StringUtils.hasText;

/** Issues short-lived download links for the files of a ticket the API key owner can see. */
@Service
@RequiredArgsConstructor
public class TicketAttachmentDownloadService {

    @Value("${openframe.tickets.presigned-url-expiration-minutes:15}")
    private int presignedUrlExpirationMinutes;

    private final TicketReadService ticketReadService;
    private final GcsPresignedUrlService gcsPresignedUrlService;

    public record DownloadUrl(String url, TicketAttachment attachment) {
    }

    /** The link always downloads: an uploaded HTML file must not open as a page in the browser. */
    @Audited(action = TICKET_ATTACHMENT_DOWNLOAD, targetId = "#ticketId", compare = false,
            details = {
                    @AuditDetail(key = ATTACHMENT_IDS, value = "{#attachmentId}"),
                    @AuditDetail(key = FILE_NAMES, value = "{#result.attachment().fileName}")})
    public DownloadUrl generateDownloadUrl(AuthPrincipal principal, String ticketId, String attachmentId) {
        ticketReadService.requireTicket(principal, ticketId);
        TicketAttachment attachment = ticketReadService.requireAttachment(ticketId, attachmentId);
        String contentType = hasText(attachment.getContentType())
                ? attachment.getContentType() : APPLICATION_OCTET_STREAM_VALUE;
        String url = gcsPresignedUrlService.generateDownloadUrl(attachment.getStoragePath(),
                Duration.ofMinutes(presignedUrlExpirationMinutes), attachment.getFileName(), contentType);
        return new DownloadUrl(url, attachment);
    }
}
