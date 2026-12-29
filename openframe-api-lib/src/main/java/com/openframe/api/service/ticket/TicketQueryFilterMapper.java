package com.openframe.api.service.ticket;

import com.openframe.api.dto.ticket.TicketFilterInput;
import com.openframe.data.document.ticket.TicketExternalRef;
import com.openframe.data.document.ticket.filter.TicketActivityCriteria;
import com.openframe.data.document.ticket.filter.TicketQueryFilter;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.List;

@Component
@RequiredArgsConstructor
public class TicketQueryFilterMapper {

    private final TicketStalenessResolver ticketStalenessResolver;
    private final TicketRequesterReader ticketRequesterReader;

    public TicketQueryFilter toQueryFilter(TicketFilterInput filter) {
        if (filter == null) {
            return new TicketQueryFilter();
        }
        TicketActivityCriteria activity = ticketStalenessResolver.resolve(filter.getActivity());
        String externalSystem = TicketExternalRef.normalizeSystem(filter.getExternalSystem());
        String externalId = TicketExternalRef.normalizeId(filter.getExternalId());
        List<String> requesterIds = ticketRequesterReader.idsOnTickets(filter.getRequesterIds());
        return TicketQueryFilter.builder()
                .statusIds(filter.getStatusIds())
                .organizationIds(filter.getOrganizationIds())
                .deviceIds(filter.getDeviceIds())
                .assigneeIds(filter.getAssigneeIds())
                .unassigned(filter.getUnassigned())
                .activity(activity)
                .escalatedByUser(filter.getEscalatedByUser())
                .hasPendingApproval(filter.getHasPendingApproval())
                .creationSources(filter.getCreationSources())
                .types(filter.getTypes())
                .externalSystem(externalSystem)
                .externalId(externalId)
                .updatedFrom(filter.getUpdatedFrom())
                .requesterIds(requesterIds)
                .dedupKey(TicketDedupKeys.normalize(filter.getDedupKey()))
                .build();
    }
}
