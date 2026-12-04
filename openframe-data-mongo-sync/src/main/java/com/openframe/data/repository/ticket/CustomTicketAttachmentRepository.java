package com.openframe.data.repository.ticket;

import com.openframe.data.document.ticket.TicketAttachment;
import lombok.Value;

/** Stores each ticket attachment once using a storage path owned by that ticket and unique within its tenant. */
public interface CustomTicketAttachmentRepository {

    TicketAttachment insertIfAbsent(TicketAttachment attachment);

    InsertionResult insertIfAbsentWithResult(TicketAttachment attachment);

    /** Keeps one link for the logical path while storing the actual path of the committed copy. */
    InsertionResult insertIfAbsentWithResult(TicketAttachment attachment, String logicalStoragePath);

    @Value
    class InsertionResult {
        TicketAttachment attachment;
        /** True only when this operation creates the link. */
        boolean inserted;
    }
}
