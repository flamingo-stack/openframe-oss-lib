package com.openframe.api.service.ticket;

import com.openframe.api.dto.ticket.CreateTicketInput;
import com.openframe.api.service.AssignmentService;
import com.openframe.api.service.ticket.spi.TicketEventListener;
import com.openframe.data.document.device.Machine;
import com.openframe.data.document.ticket.Ticket;
import com.openframe.data.document.ticket.TicketCreationSource;
import com.openframe.data.repository.device.MachineRepository;
import com.openframe.data.repository.organization.OrganizationRepository;
import com.openframe.data.repository.ticket.TicketRepository;
import com.openframe.data.repository.user.UserRepository;
import com.openframe.security.authentication.ActorType;
import com.openframe.security.authentication.AuthPrincipal;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Spy;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class TicketServiceCreationSourceTest {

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
    @Mock private TicketQueryFilterMapper ticketQueryFilterMapper;
    @Mock private TicketRequesters ticketRequesters;
    @Mock private SignInMark signInMark;
    @Spy private List<TicketEventListener> listeners = new ArrayList<>();
    @InjectMocks private TicketService service;

    private final AuthPrincipal admin = AuthPrincipal.builder().id("admin-1").actorType(ActorType.ADMIN).build();
    private final AuthPrincipal agent = AuthPrincipal.builder().id("agent-1").actorType(ActorType.AGENT)
            .machineId("machine-1").build();

    @BeforeEach
    void setUp() {
        when(ticketRepository.save(any(Ticket.class))).thenAnswer(invocation -> invocation.getArgument(0));
        when(ticketNumberService.getNextTicketNumber()).thenReturn(7);
    }

    @Test
    void createTicket_adminThroughTheApi_storedAsApi() {
        // execution
        service.createTicket(admin, input().creationSource(TicketCreationSource.API).build());

        // verifications
        assertThat(savedTicket().getCreationSource()).isEqualTo(TicketCreationSource.API);
    }

    @Test
    void createTicket_adminWithoutSource_storedAsDashboard() {
        // execution
        service.createTicket(admin, input().build());

        // verifications
        assertThat(savedTicket().getCreationSource()).isEqualTo(TicketCreationSource.ADMIN_DASHBOARD);
    }

    @Test
    void createTicket_agentEvenWithSource_storedAsFaeForm() {
        // setup
        Machine machine = new Machine();
        machine.setMachineId("machine-1");
        when(machineRepository.findByMachineId("machine-1")).thenReturn(Optional.of(machine));

        // execution
        service.createTicket(agent, input().creationSource(TicketCreationSource.API).build());

        // verifications
        assertThat(savedTicket().getCreationSource()).isEqualTo(TicketCreationSource.FAE_FORM);
    }

    private static CreateTicketInput.CreateTicketInputBuilder input() {
        return CreateTicketInput.builder().title("Printer is offline");
    }

    private Ticket savedTicket() {
        ArgumentCaptor<Ticket> saved = ArgumentCaptor.forClass(Ticket.class);
        verify(ticketRepository).save(saved.capture());
        return saved.getValue();
    }
}
