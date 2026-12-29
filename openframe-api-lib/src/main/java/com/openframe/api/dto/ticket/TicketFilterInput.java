package com.openframe.api.dto.ticket;

import com.openframe.data.document.ticket.TicketCreationSource;
import com.openframe.data.document.ticket.TicketType;
import com.openframe.data.document.ticket.filter.TicketActivityFilter;
import jakarta.validation.constraints.Size;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.Instant;
import java.util.List;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class TicketFilterInput {
    /** Filter by lifecycle status ids. */
    @Size(max = 50)
    private List<String> statusIds;
    @Size(max = 50)
    private List<String> organizationIds;
    /** Filter by linked device: machine ids, the same id {@code UpdateTicketInput.deviceId} takes. */
    @Size(max = 50)
    private List<String> deviceIds;
    @Size(max = 50)
    private List<String> assigneeIds;
    /**
     * true keeps tickets with no assignee (a null or never written one), or one of {@link #assigneeIds} when both are
     * given; false and null do not filter. A deleted assignee still counts as an assignee.
     */
    private Boolean unassigned;
    @Size(max = 50)
    private List<String> requesterIds;
    @Size(max = 20)
    private List<String> tagIds;
    /** true keeps only tickets with client-chat messages the caller has not read; false and null do not filter. */
    private Boolean hasUnreadNotifications;
    @Size(max = 3)
    private List<TicketActivityFilter> activity;
    /** true keeps only tickets the client escalated; false the others (a null document value counts as false). */
    private Boolean escalatedByUser;
    /** true keeps only tickets whose chat waits on an approval request; false keeps the others; null does not filter. */
    private Boolean hasPendingApproval;
    /** Keeps only tickets created through one of these sources; null and empty do not filter. */
    private List<TicketCreationSource> creationSources;
    private List<TicketType> types;
    /** Together with externalId: the ticket holding this PSA reference. */
    @Size(max = 50)
    private String externalSystem;
    @Size(max = 100)
    private String externalId;
    /** Edited or with new activity at or after this time; null does not filter. */
    private Instant updatedFrom;
    /** The alert dedup key the ticket was created with; null does not filter. */
    private String dedupKey;
    //TODO Backward compatibility alias. Remove after FE alignment
    @Deprecated
    private List<String> labelIds;
}
