package com.openframe.data.repository.ticket;

import com.openframe.data.document.ticket.TicketAttachment;
import lombok.Value;

/** Stores each ticket attachment once using a storage path owned by that ticket and unique within its tenant. */
public interface CustomTicketAttachmentRepository {

    TicketAttachment insertIfAbsent(TicketAttachment attachment);

    InsertionResult insertIfAbsentWithResult(TicketAttachment attachment);

    @Value
    class InsertionResult {
        TicketAttachment attachment;
        boolean inserted;
    }
}
