package com.openframe.api.service.ticket;

import com.openframe.api.dto.ticket.CreateTicketInput;
import com.openframe.api.dto.ticket.TicketCreation;
import com.openframe.data.document.ticket.Ticket;
import com.openframe.data.document.ticket.TicketRepeatDigest;
import com.openframe.data.repository.ticket.TicketRepository;
import com.openframe.security.authentication.AuthPrincipal;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.time.Instant;
import java.util.Optional;

/**
 * Creates a ticket, or adds an alert repeat to the open ticket that holds its dedup key. A repeat only counts:
 * the rest of the request is ignored, and a note is added only when the alert's content changed.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class TicketDedupService {

    private final TicketService ticketService;
    private final TicketRepository ticketRepository;
    private final TicketNoteService ticketNoteService;

    public TicketCreation createOrRepeat(AuthPrincipal principal, CreateTicketInput input) {
        String dedupKey = TicketDedupKeys.normalize(input.getDedupKey());
        if (dedupKey == null) {
            return new TicketCreation(ticketService.createTicket(principal, input), true);
        }
        return repeat(principal, dedupKey, input)
                .orElseGet(() -> create(principal, dedupKey, input));
    }

    // Not transactional: a create that loses the race to the unique index must not roll the repeat back.
    private TicketCreation create(AuthPrincipal principal, String dedupKey, CreateTicketInput input) {
        try {
            return new TicketCreation(ticketService.createTicket(principal, input), true);
        } catch (DuplicateKeyException duplicate) {
            return repeat(principal, dedupKey, input).orElseThrow(() -> duplicate);
        }
    }

    private Optional<TicketCreation> repeat(AuthPrincipal principal, String dedupKey, CreateTicketInput input) {
        return ticketRepository.recordRepeat(dedupKey, Instant.now())
                .map(ticket -> {
                    noteIfChanged(principal, ticket, input);
                    log.info("Alert repeat {} added to ticket {}", ticket.getRepeatCount(), ticket.getId());
                    return new TicketCreation(ticket, false);
                });
    }

    private void noteIfChanged(AuthPrincipal principal, Ticket ticket, CreateTicketInput input) {
        String digest = TicketRepeatDigest.of(input.getTitle(), input.getDescription());
        if (digest.equals(ticket.getLastRepeatDigest())) {
            return;
        }
        ticketNoteService.addNote(principal, ticket.getId(), noteContent(input));
        ticketRepository.updateLastRepeatDigest(ticket.getId(), digest);
        ticket.setLastRepeatDigest(digest);
    }

    private static String noteContent(CreateTicketInput input) {
        return StringUtils.hasText(input.getDescription())
                ? input.getTitle() + "\n\n" + input.getDescription()
                : input.getTitle();
    }
}
