package com.openframe.api.dto.ticket;

import com.openframe.data.document.ticket.Ticket;

/** The ticket a create request landed on: a new one, or the open ticket an alert repeat was added to. */
public record TicketCreation(Ticket ticket, boolean created) {
}
