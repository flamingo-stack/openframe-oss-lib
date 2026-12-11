package com.openframe.api.service.ticket;

import com.openframe.api.dto.ticket.TicketFilterInput;
import com.openframe.api.service.AssignmentService;
import com.openframe.core.exception.ErrorCode;
import com.openframe.core.exception.ForbiddenException;
import com.openframe.data.repository.device.MachineRepository;
import com.openframe.data.repository.organization.OrganizationRepository;
import com.openframe.data.repository.ticket.TicketRepository;
import com.openframe.data.repository.user.UserRepository;
import com.openframe.security.authentication.ActorType;
import com.openframe.security.authentication.AuthPrincipal;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class TicketServiceArchiveResolvedTest {

    @Mock private TicketRepository ticketRepository;
    @Mock private TicketNumberService ticketNumberService;
    @Mock private TicketTagService ticketTagService;
    @Mock private TicketIdsForFilter ticketIdsForFilter;
    @Mock private MachineRepository machineRepository;
    @Mock private OrganizationRepository organizationRepository;
    @Mock private UserRepository userRepository;
    @Mock private AssignmentService assignmentService;
    @Mock private TicketLifecycleService ticketLifecycleService;
    @Mock private TicketResolverStamp ticketResolverStamp;

    @InjectMocks private TicketService service;

    private final AuthPrincipal admin = principal(ActorType.ADMIN);
    private final TicketFilterInput filter = TicketFilterInput.builder()
            .statusIds(List.of("st-resolved"))
            .build();

    @Test
    void archiveResolved_returnsTheArchivedCount() {
        when(ticketLifecycleService.archiveResolvedTickets(admin, filter)).thenReturn(List.of("ticket-1", "ticket-2"));

        assertThat(service.archiveResolvedTickets(admin, filter)).isEqualTo(2);
    }

    @Test
    void archiveResolved_nothingMatched_returnsZero() {
        when(ticketLifecycleService.archiveResolvedTickets(admin, filter)).thenReturn(List.of());

        assertThat(service.archiveResolvedTickets(admin, filter)).isZero();
    }

    @Test
    void archiveResolved_byNonAdmin_isRejected() {
        AuthPrincipal agent = principal(ActorType.AGENT);
        when(ticketLifecycleService.archiveResolvedTickets(agent, filter))
                .thenThrow(new ForbiddenException(ErrorCode.FORBIDDEN, "Operation requires ADMIN access"));

        assertThatThrownBy(() -> service.archiveResolvedTickets(agent, filter))
                .isInstanceOf(ForbiddenException.class);
    }

    private static AuthPrincipal principal(ActorType actorType) {
        return AuthPrincipal.builder().id("actor-1").actorType(actorType).build();
    }
}
