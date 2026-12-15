package com.openframe.api.service.ticket;

import com.openframe.api.dto.ticket.CreateTicketInput;
import com.openframe.api.service.AssignmentService;
import com.openframe.api.service.ticket.spi.TicketEventListener;
import com.openframe.data.document.ticket.Ticket;
import com.openframe.data.document.ticket.TicketCreationSource;
import com.openframe.data.document.ticket.TicketType;
import com.openframe.data.repository.device.MachineRepository;
import com.openframe.data.repository.organization.OrganizationRepository;
import com.openframe.data.repository.ticket.TicketRepository;
import com.openframe.data.repository.user.UserRepository;
import com.openframe.security.authentication.ActorType;
import com.openframe.security.authentication.AuthPrincipal;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Spy;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class TicketServiceTicketTypeTest {

    private static final String INSIGHT_ID = "76a7482b-6daa-3354-8671-d41d70d51abb";
    private static final String INSIGHT_GROUP_ID = "6b15f0a683bddf2060dcdbe6";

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
    @Mock private TicketStalenessResolver ticketStalenessResolver;
    @Spy private List<TicketEventListener> listeners = new ArrayList<>();

    @InjectMocks private TicketService service;

    private final AuthPrincipal admin = AuthPrincipal.builder().id("admin-1").actorType(ActorType.ADMIN).build();
    private final AuthPrincipal agent = AuthPrincipal.builder().id("agent-1").actorType(ActorType.AGENT).build();

    @BeforeEach
    void setUp() {
        when(ticketRepository.save(any(Ticket.class))).thenAnswer(invocation -> {
            Ticket ticket = invocation.getArgument(0);
            ticket.setId("ticket-" + ticket.getTitle());
            return ticket;
        });
        when(ticketNumberService.getNextTicketNumber()).thenReturn(7);
    }

    @Test
    void createTicket_adminWithInsightGroupId_incident() {
        // setup
        CreateTicketInput input = fromInsightGroup("Firewall off");

        // execution
        Ticket created = service.createTicket(admin, input);

        // verifications
        assertThat(created.getType()).isEqualTo(TicketType.INCIDENT);
        assertThat(created.getCreationSource()).isEqualTo(TicketCreationSource.ADMIN_DASHBOARD);
    }

    @Test
    void createTicket_adminWithInsightIdOnly_supportRequest() {
        // setup
        CreateTicketInput fromInsight = CreateTicketInput.builder().title("Disk almost full")
                .insightId(INSIGHT_ID).build();
        CreateTicketInput blankGroup = CreateTicketInput.builder().title("Disk almost full again")
                .insightId(INSIGHT_ID).insightGroupId("  ").build();
        CreateTicketInput standalone = CreateTicketInput.builder().title("Printer offline").build();
        CreateTicketInput fromInsightGroup = fromInsightGroup("Firewall off");

        // execution
        Ticket insightTicket = service.createTicket(admin, fromInsight);
        Ticket blankGroupTicket = service.createTicket(admin, blankGroup);
        Ticket standaloneTicket = service.createTicket(admin, standalone);
        Ticket groupTicket = service.createTicket(admin, fromInsightGroup);

        // verifications
        assertThat(insightTicket.getType()).isEqualTo(TicketType.SUPPORT_REQUEST);
        assertThat(blankGroupTicket.getType()).isEqualTo(TicketType.SUPPORT_REQUEST);
        assertThat(standaloneTicket.getType()).isEqualTo(TicketType.SUPPORT_REQUEST);
        assertThat(groupTicket.getType()).isEqualTo(TicketType.INCIDENT);
    }

    @Test
    void createTicket_clientFormWithInsightGroupId_supportRequest() {
        // setup
        CreateTicketInput clientInput = fromInsightGroup("Laptop is slow");
        CreateTicketInput adminInput = fromInsightGroup("Firewall off");

        // execution
        Ticket clientTicket = service.createTicket(agent, clientInput);
        Ticket adminTicket = service.createTicket(admin, adminInput);

        // verifications
        assertThat(clientTicket.getType()).isEqualTo(TicketType.SUPPORT_REQUEST);
        assertThat(clientTicket.getCreationSource()).isEqualTo(TicketCreationSource.FAE_FORM);
        assertThat(adminTicket.getType()).isEqualTo(TicketType.INCIDENT);
    }

    private static CreateTicketInput fromInsightGroup(String title) {
        return CreateTicketInput.builder().title(title).insightGroupId(INSIGHT_GROUP_ID).build();
    }
}
