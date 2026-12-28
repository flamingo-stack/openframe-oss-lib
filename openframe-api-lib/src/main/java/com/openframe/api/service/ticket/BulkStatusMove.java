package com.openframe.api.service.ticket;

import com.openframe.api.service.ticket.spi.TicketWriteInterceptor;
import com.openframe.data.document.ticket.Ticket;
import com.openframe.data.document.ticket.TicketStatusDefinition;
import com.openframe.data.repository.ticket.TicketRepository;
import com.openframe.security.authentication.AuthPrincipal;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.TransientDataAccessException;

import java.util.List;
import java.util.Optional;

/**
 * Moves the tickets of a bulk change one by one. A ticket another write keeps busy stays where it is: the ones already
 * moved are committed, so failing halfway would lose their audit records and listeners.
 */
@Slf4j
@RequiredArgsConstructor
class BulkStatusMove {

    private final TicketRepository ticketRepository;
    private final TicketWriteInterceptor writeInterceptor;
    private final AuthPrincipal principal;
    private final TicketStatusDefinition from;
    private final TicketStatusDefinition to;

    /** The tickets that were moved, as they were before it. */
    List<Ticket> move(List<Ticket> tickets) {
        return tickets.stream()
                .map(this::moveOne)
                .flatMap(Optional::stream)
                .toList();
    }

    private Optional<Ticket> moveOne(Ticket ticket) {
        try {
            return writeInterceptor.onStatusMove(principal, from, () -> ticketRepository
                    .moveFromStatus(ticket.getId(), from.getId(), to.getId(), to.getKind()));
        } catch (TransientDataAccessException e) {
            log.warn("Ticket {} is not moved from status {} to {} with the others: another write keeps it busy",
                    ticket.getId(), from.getId(), to.getId(), e);
            return Optional.empty();
        }
    }
}
