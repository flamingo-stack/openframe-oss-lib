package com.openframe.data.document.ticket;

/** Identifies OpenFrame automation as the ticket reporter. */
public final class SystemTicketOwner extends TicketOwner {

    public SystemTicketOwner() {
        this.type = TicketOwnerType.SYSTEM;
    }
}
