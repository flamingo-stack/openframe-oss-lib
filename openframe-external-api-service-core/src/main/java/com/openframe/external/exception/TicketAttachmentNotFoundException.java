package com.openframe.external.exception;

import com.openframe.core.exception.ErrorCode;
import com.openframe.core.exception.NotFoundException;

public class TicketAttachmentNotFoundException extends NotFoundException {
    public TicketAttachmentNotFoundException(String attachmentId) {
        super(ErrorCode.TICKET_ATTACHMENT_NOT_FOUND, "Ticket attachment not found: " + attachmentId);
    }
}
