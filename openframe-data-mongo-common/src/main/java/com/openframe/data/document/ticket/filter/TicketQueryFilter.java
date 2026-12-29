package com.openframe.data.document.ticket.filter;

import com.openframe.data.document.ticket.TicketStatusKind;
import com.openframe.data.document.ticket.TicketCreationSource;
import com.openframe.data.document.ticket.TicketType;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.Instant;
import java.util.List;

/**
 * Filter object for ticket queries.
 * Follows the same pattern as MachineQueryFilter.
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class TicketQueryFilter {
    private List<String> statusIds;
    private List<TicketStatusKind> statusKinds;
    private List<Integer> ticketNumbers;
    private List<String> organizationIds;
    private List<String> assigneeIds;
    /** true also keeps tickets with no assignee, together with {@link #assigneeIds}; false and null do not filter. */
    private Boolean unassigned;
    private List<String> tagIds;
    private List<String> deviceIds;
    private List<TicketCreationSource> creationSources;
    private List<TicketType> types;
    private Instant createdAtFrom;
    private Instant createdAtTo;
    private TicketActivityCriteria activity;
    private Boolean escalatedByUser;
    private Boolean hasPendingApproval;
    private String externalSystem;
    private String externalId;
    /** Edited (updatedAt) or with new activity (lastActivityAt) at or after this time. */
    private Instant updatedFrom;
    private List<String> requesterIds;
    private String dedupKey;
}
