package com.openframe.api.service.ticket;

import com.openframe.api.dto.ticket.CreateTicketInput;
import com.openframe.api.dto.ticket.TicketCreation;
import com.openframe.api.exception.ticket.TicketExternalRefConflictException;
import com.openframe.audit.AuditedMethodRunner;
import com.openframe.data.document.ticket.Ticket;
import com.openframe.data.document.ticket.TicketRepeatDigest;
import com.openframe.data.repository.ticket.TicketRepository;
import com.openframe.security.authentication.AuthPrincipal;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.dao.OptimisticLockingFailureException;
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
    private final AuditedMethodRunner auditedMethodRunner;

    public TicketCreation createOrRepeat(AuthPrincipal principal, CreateTicketInput input) {
        String dedupKey = TicketDedupKeys.normalize(input.getDedupKey());
        if (dedupKey == null) {
            Ticket created = ticketService.createTicket(principal, input);
            return new TicketCreation(created, true);
        }
        return repeat(principal, dedupKey, input)
                .orElseGet(() -> create(principal, dedupKey, input));
    }

    // Not transactional: a create that loses the race must not roll the repeat back. The loser sees a duplicate
    // key once the winner committed, a write conflict while the winner's outbox transaction is still open, or the
    // winner's externalRef when the alert carries one.
    // The audit keeps no failed create for it either.
    private TicketCreation create(AuthPrincipal principal, String dedupKey, CreateTicketInput input) {
        return auditedMethodRunner.runOrRecover(
                () -> new TicketCreation(ticketService.createTicket(principal, input), true),
                failure -> lostRace(failure) ? repeat(principal, dedupKey, input) : Optional.empty());
    }

    private static boolean lostRace(RuntimeException failure) {
        return failure instanceof DuplicateKeyException
                || failure instanceof OptimisticLockingFailureException
                || failure instanceof TicketExternalRefConflictException;
    }

    private Optional<TicketCreation> repeat(AuthPrincipal principal, String dedupKey, CreateTicketInput input) {
        return ticketRepository.recordRepeat(dedupKey, Instant.now())
                .map(ticket -> repeated(principal, ticket, input));
    }

    private TicketCreation repeated(AuthPrincipal principal, Ticket ticket, CreateTicketInput input) {
        noteIfChanged(principal, ticket, input);
        log.info("Alert repeat {} added to ticket {}", ticket.getRepeatCount(), ticket.getId());
        return new TicketCreation(ticket, false);
    }

    private void noteIfChanged(AuthPrincipal principal, Ticket ticket, CreateTicketInput input) {
        String digest = TicketRepeatDigest.of(input.getTitle(), input.getDescription());
        if (!claimNewDigest(ticket, digest)) {
            return;
        }
        String content = noteContent(input);
        ticketNoteService.addNote(principal, ticket.getId(), content);
    }

    // Of two repeats with the same new text only one claims the digest, so only one adds the note.
    private boolean claimNewDigest(Ticket ticket, String digest) {
        String previousDigest = ticket.getLastRepeatDigest();
        return !digest.equals(previousDigest)
                && ticketRepository.updateLastRepeatDigest(ticket.getId(), previousDigest, digest);
    }

    private static String noteContent(CreateTicketInput input) {
        return StringUtils.hasText(input.getDescription())
                ? input.getTitle() + "\n\n" + input.getDescription()
                : input.getTitle();
    }
}
