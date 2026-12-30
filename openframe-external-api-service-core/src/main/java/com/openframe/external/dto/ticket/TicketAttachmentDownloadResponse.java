package com.openframe.external.dto.ticket;

import io.swagger.v3.oas.annotations.media.Schema;

@Schema(description = "Signed download link for a ticket attachment")
public record TicketAttachmentDownloadResponse(
        @Schema(description = "Short-lived signed URL to GET the file bytes from")
        String downloadUrl
) {
}
