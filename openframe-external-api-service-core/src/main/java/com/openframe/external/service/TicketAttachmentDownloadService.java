package com.openframe.external.service;

import com.openframe.data.document.ticket.TicketAttachment;
import com.openframe.data.service.GcsPresignedUrlService;
import com.openframe.security.authentication.AuthPrincipal;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
public class TicketAttachmentDownloadService {

    private int presignedUrlExpirationMinutes;

    private final TicketReadService ticketReadService;
    private final GcsPresignedUrlService gcsPresignedUrlService;

    public record DownloadUrl(String url, TicketAttachment attachment) {
    }

    public DownloadUrl generateDownloadUrl(AuthPrincipal principal, String ticketId, String attachmentId) {
        throw new UnsupportedOperationException("Not implemented yet");
    }
}
