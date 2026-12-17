package com.openframe.api.service.ticket;

import com.openframe.api.dto.ticket.CreateTicketInput;
import com.openframe.api.dto.ticket.TicketCreation;
import com.openframe.data.repository.ticket.TicketRepository;
import com.openframe.security.authentication.AuthPrincipal;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

/** Creates a ticket, or adds an alert repeat to the open ticket that holds its dedup key. */
@Service
@RequiredArgsConstructor
public class TicketDedupService {

    private final TicketService ticketService;
    private final TicketRepository ticketRepository;
    private final TicketNoteService ticketNoteService;

    public TicketCreation createOrRepeat(AuthPrincipal principal, CreateTicketInput input) {
        throw new UnsupportedOperationException("not implemented");
    }
}
