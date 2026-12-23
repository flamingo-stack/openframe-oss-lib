package com.openframe.data.repository.ticket;

import com.openframe.data.document.ticket.Ticket;
import com.openframe.data.document.ticket.TicketStatusKind;
import com.openframe.data.document.ticket.filter.TicketQueryFilter;
import com.openframe.data.model.ClientOwnerScope;
import com.openframe.data.repository.cursor.CursorPosition;
import com.openframe.data.repository.cursor.KeysetCursor;
import org.springframework.data.mongodb.core.query.Query;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;

public interface TicketRepositoryOperations {

    default Query buildTicketQuery(TicketQueryFilter filter) {
        return buildTicketQuery(filter, null, null, null);
    }

    /**
     * @param ownerScope restricts the result to the tickets a device may see (AGENT principals), null for
     *                   an unrestricted (admin) query
     */
    Query buildTicketQuery(TicketQueryFilter filter, String search,
                           List<String> restrictToTicketIds, ClientOwnerScope ownerScope);

    List<Ticket> findTicketsWithCursor(Query query, CursorPosition position, boolean backward, int limit,
                                       String sortField, String sortDirection);

    KeysetCursor keysetCursor(Ticket ticket, String sortField, String sortDirection);

    long countTickets(Query query);

    Map<TicketStatusKind, Long> countTicketsByStatusKind();

    Map<String, Long> countTicketsByStatusId();

    long getTotalCount();

    Optional<Long> getAverageResolutionTimeMs();

    int reassignTicketsToStatus(String fromStatusId, String toStatusId, TicketStatusKind toKind);

    List<Ticket> findAuditFieldsByStatusId(String statusId);

    Optional<Ticket> moveFromStatus(String ticketId, String fromStatusId, String toStatusId, TicketStatusKind toKind);

    void updateTitle(String ticketId, String title);

    long updateAssignedName(String assignedTo, String assignedName);

    long updateResolvedByName(String resolvedById, String resolvedByName);

    long updateOrganizationName(String organizationId, String organizationName);

    long updateDeviceHostname(String deviceId, String deviceHostname);

    long moveRequester(Collection<String> fromProfileIds, String toProfileId);

    long keepRemovedRequester(Collection<String> profileIds, String name, String phone);

    long countByRequesters(Collection<String> profileIds);

    long moveOwnerPerson(Collection<String> fromProfileIds, String toProfileId);

    void updatePendingApproval(String ticketId, boolean pending);

    /**
     * Stamps the ticket's last activity and returns the stamped document, so a caller that has to
     * broadcast the change gets {@code statusId} and {@code awaitingClientSince} from the same round
     * trip. Deliberately does not touch {@code updatedAt}.
     */
    Optional<Ticket> updateLastActivityAt(String ticketId, Instant lastActivityAt);

    /** Stamps activity and sets (or, with a null {@code awaitingSince}, clears) the client wait. */
    Optional<Ticket> updateActivityAndAwaiting(String ticketId, Instant lastActivityAt, Instant awaitingSince);

    boolean isSortableField(String field);

    /** Counts a repeat on the open ticket that holds the dedup key; empty when no open ticket holds it. */
    Optional<Ticket> recordRepeat(String dedupKey, Instant at);

    /** Whether an open ticket other than {@code ticketId} holds the dedup key. */
    boolean isDedupKeyHeldByAnotherOpenTicket(String dedupKey, String ticketId);

    /** Replaces the last repeat digest if it is still {@code expectedDigest}; false when another repeat got there first. */
    boolean updateLastRepeatDigest(String ticketId, String expectedDigest, String digest);

    String getDefaultSortField();
}
