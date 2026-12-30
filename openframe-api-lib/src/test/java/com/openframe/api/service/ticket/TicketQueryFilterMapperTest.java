package com.openframe.api.service.ticket;

import com.openframe.api.dto.ticket.TicketFilterInput;
import com.openframe.data.document.ticket.TicketCreationSource;
import com.openframe.data.document.ticket.TicketType;
import com.openframe.data.document.ticket.filter.TicketActivityCriteria;
import com.openframe.data.document.ticket.filter.TicketActivityFilter;
import com.openframe.data.document.ticket.filter.TicketQueryFilter;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class TicketQueryFilterMapperTest {

    private static final List<TicketActivityFilter> STALE = List.of(TicketActivityFilter.STALE);
    private static final Instant UPDATED_FROM = Instant.parse("2026-12-01T10:00:00Z");

    @Mock private TicketStalenessResolver ticketStalenessResolver;
    @Mock private TicketRequesterReader ticketRequesterReader;

    @InjectMocks private TicketQueryFilterMapper mapper;

    @Test
    void toQueryFilter_everyFilterSet_allPassedOn() {
        // setup
        TicketActivityCriteria staleCriteria = TicketActivityCriteria.builder().filters(STALE).build();
        when(ticketStalenessResolver.resolve(STALE)).thenReturn(staleCriteria);
        when(ticketRequesterReader.idsOnTickets(List.of("profile-1"))).thenReturn(List.of("profile-1", "profile-folded"));
        TicketFilterInput filter = TicketFilterInput.builder()
                .requesterIds(List.of("profile-1"))
                .statusIds(List.of("status-1"))
                .organizationIds(List.of("org-1"))
                .deviceIds(List.of("machine-1"))
                .assigneeIds(List.of("user-1"))
                .unassigned(true)
                .activity(STALE)
                .escalatedByUser(true)
                .hasPendingApproval(false)
                .creationSources(List.of(TicketCreationSource.EMAIL))
                .types(List.of(TicketType.INCIDENT))
                .externalSystem(" Halo ")
                .externalId(" 48213 ")
                .updatedFrom(UPDATED_FROM)
                .build();

        // execution
        TicketQueryFilter queryFilter = mapper.toQueryFilter(filter);

        // verifications
        TicketQueryFilter expected = TicketQueryFilter.builder()
                .requesterIds(List.of("profile-1", "profile-folded"))
                .statusIds(List.of("status-1"))
                .organizationIds(List.of("org-1"))
                .deviceIds(List.of("machine-1"))
                .assigneeIds(List.of("user-1"))
                .unassigned(true)
                .activity(staleCriteria)
                .escalatedByUser(true)
                .hasPendingApproval(false)
                .creationSources(List.of(TicketCreationSource.EMAIL))
                .types(List.of(TicketType.INCIDENT))
                .externalSystem("halo")
                .externalId("48213")
                .updatedFrom(UPDATED_FROM)
                .build();
        assertThat(queryFilter).isEqualTo(expected);
    }

    @Test
    void toQueryFilter_noFilter_nothingNarrowed() {
        // execution
        TicketQueryFilter queryFilter = mapper.toQueryFilter(null);

        // verifications
        assertThat(queryFilter).isEqualTo(new TicketQueryFilter());
    }
}
