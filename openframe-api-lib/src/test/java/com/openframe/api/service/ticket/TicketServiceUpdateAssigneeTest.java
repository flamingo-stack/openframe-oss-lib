package com.openframe.api.service.ticket;

import com.openframe.api.dto.ticket.UpdateTicketInput;
import com.openframe.api.service.ApiAudit;
import com.openframe.api.service.AssignmentService;
import com.openframe.api.service.device.ClientOwnerScopeResolver;
import com.openframe.data.document.ticket.Ticket;
import com.openframe.data.document.user.User;
import com.openframe.data.repository.device.MachineRepository;
import com.openframe.data.repository.organization.OrganizationRepository;
import com.openframe.data.repository.ticket.TicketRepository;
import com.openframe.data.repository.user.UserRepository;
import com.openframe.security.authentication.ActorType;
import com.openframe.security.authentication.AuthPrincipal;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;
import java.util.Optional;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class TicketServiceUpdateAssigneeTest {

    private static final String TICKET_ID = "t-1";
    private static final AuthPrincipal ADMIN = AuthPrincipal.builder().id("admin-1").actorType(ActorType.ADMIN).build();

    @Mock private TicketRepository ticketRepository;
    @Mock private TicketNumberService ticketNumberService;
    @Mock private TicketTagService ticketTagService;
    @Mock private TicketIdsForFilter ticketIdsForFilter;
    @Mock private TicketQueryFilterMapper ticketQueryFilterMapper;
    @Mock private MachineRepository machineRepository;
    @Mock private OrganizationRepository organizationRepository;
    @Mock private UserRepository userRepository;
    @Mock private AssignmentService assignmentService;
    @Mock private TicketLifecycleService ticketLifecycleService;
    @Mock private TicketResolverStamp ticketResolverStamp;
    @Mock private ClientOwnerScopeResolver clientOwnerScopeResolver;
    @Mock private ApiAudit apiAudit;
    @Mock private TicketRequesters ticketRequesters;

    private TicketService service;

    @BeforeEach
    void setUp() {
        service = new TicketService(ticketRepository, ticketNumberService, ticketTagService, ticketIdsForFilter,
                ticketQueryFilterMapper, machineRepository, organizationRepository, userRepository, assignmentService,
                ticketLifecycleService, ticketResolverStamp, clientOwnerScopeResolver, List.of(), apiAudit,
                ticketRequesters, mock(SignInMark.class));
    }

    @Test
    void updateTicket_anotherAssignee_recordsTheAssignmentWithTheChange() {
        Ticket ticket = givenTicketAssignedTo("u-old");
        givenUser("u-new");

        service.updateTicket(ADMIN, TICKET_ID, UpdateTicketInput.builder().id(TICKET_ID).assigneeId("u-new").build());

        verify(apiAudit).recordTicketAssigneeChange(TICKET_ID, "u-new", "u-old", "Name u-old", ticket);
    }

    @Test
    void updateTicket_sameAssignee_passesTheUnchangedAssigneeToTheAudit() {
        Ticket ticket = givenTicketAssignedTo("u-1");
        givenUser("u-1");

        service.updateTicket(ADMIN, TICKET_ID, UpdateTicketInput.builder().id(TICKET_ID).assigneeId("u-1").build());

        verify(apiAudit).recordTicketAssigneeChange(TICKET_ID, "u-1", "u-1", "Name u-1", ticket);
    }

    private Ticket givenTicketAssignedTo(String assigneeId) {
        Ticket ticket = Ticket.builder().id(TICKET_ID).assignedTo(assigneeId).assignedName("Name " + assigneeId).build();
        when(ticketRepository.findById(TICKET_ID)).thenReturn(Optional.of(ticket));
        when(ticketRepository.save(ticket)).thenReturn(ticket);
        return ticket;
    }

    private void givenUser(String userId) {
        User user = new User();
        user.setId(userId);
        user.setFirstName("Name");
        user.setLastName(userId);
        when(userRepository.findById(userId)).thenReturn(Optional.of(user));
    }
}
