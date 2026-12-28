package com.openframe.api.service.ticket.spi;

import com.openframe.data.document.ticket.Ticket;
import com.openframe.data.document.ticket.TicketStatusDefinition;
import com.openframe.security.authentication.AuthPrincipal;

import java.util.Optional;
import java.util.function.Supplier;

/**
 * Runs around the database write of a ticket, for work that must commit or roll back with it. A
 * {@link TicketEventListener} is called after the write and cannot do that. An implementation returns the write's
 * result and calls it exactly once, except in {@link #onStatusMove}.
 */
public interface TicketWriteInterceptor {

    TicketWriteInterceptor NONE = new TicketWriteInterceptor() {
    };

    /** A new ticket; {@code principal} is null when the system creates it. */
    default Ticket onCreate(AuthPrincipal principal, Supplier<Ticket> write) {
        return write.get();
    }

    /**
     * Whether a bulk change of statuses has to go ticket by ticket through {@link #onStatusMove}; one update of all of
     * them is cheaper when nobody needs that.
     */
    default boolean needsEachStatusChange() {
        return false;
    }

    /**
     * A move out of the {@code from} status; the write returns empty when the ticket was not moved
     * after all, and may return only a part of the ticket's fields.
     */
    default Optional<Ticket> onStatusChange(AuthPrincipal principal, TicketStatusDefinition from,
                                            Supplier<Optional<Ticket>> write) {
        return write.get();
    }

    /**
     * One ticket of a bulk status change. The write moves the ticket only while it is still in the {@code from} status,
     * so an implementation may run it again after a conflict with another write.
     */
    default Optional<Ticket> onStatusMove(AuthPrincipal principal, TicketStatusDefinition from,
                                          Supplier<Optional<Ticket>> write) {
        return onStatusChange(principal, from, write);
    }
}
