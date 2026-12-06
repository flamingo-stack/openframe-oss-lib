package com.openframe.data.repository.ticket;

import com.openframe.data.document.ticket.TicketAttachment;

/** Carries the stored attachment and whether this attempt created its ticket link. */
public record TicketAttachmentInsertionResult(TicketAttachment attachment, boolean inserted) {
}
