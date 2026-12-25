package com.openframe.api.service.ticket;

import com.openframe.api.dto.ticket.CreateTicketInput;
import com.openframe.api.dto.ticket.SystemTicketCommand;
import com.openframe.api.service.AssignmentService;
import com.openframe.api.service.device.ClientOwnerScopeResolver;
import com.openframe.api.service.ticket.spi.TicketEventListener;
import com.openframe.data.document.device.Machine;
import com.openframe.data.document.organization.Organization;
import com.openframe.data.document.ticket.AdminTicketOwner;
import com.openframe.data.document.ticket.ClientTicketOwner;
import com.openframe.data.document.ticket.EmailTicketOwner;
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
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Spy;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class TicketServiceSignInMarkTest {

    private static final String MACHINE = "machine-1";
    private static final String CUSTOMER = "org-1";
    private static final String CHAT_MACHINE = "machine-chat";
    private static final String CHAT_CUSTOMER = "org-chat";
    private static final String PERSON_ID = "profile-1";
    private static final String TITLE = "Printer is offline";
    private static final String DESCRIPTION = "It stopped after the update";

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
    @Mock private TicketRequesters ticketRequesters;
    @Mock private SignInMark signInMark;
    @Spy private List<TicketEventListener> listeners = new ArrayList<>();

    @InjectMocks private TicketService service;

    private final AuthPrincipal nobodySignedIn = agent(MACHINE, null);
    private final AuthPrincipal signedIn = agent(MACHINE, PERSON_ID);

    @BeforeEach
    void setUp() {
        lenient().when(ticketRepository.save(any(Ticket.class))).thenAnswer(invocation -> invocation.getArgument(0));
        lenient().when(ticketNumberService.getNextTicketNumber()).thenReturn(7);
    }

    @Test
    void createTicket_nobodySignedInWhereSignInIsRequired_marked() {
        // setup
        givenMachine(MACHINE, CUSTOMER);
        when(signInMark.isDueAt(CUSTOMER)).thenReturn(true);
        CreateTicketInput input = CreateTicketInput.builder().title(TITLE).build();

        // execution
        Ticket created = service.createTicket(nobodySignedIn, input);

        // verifications
        assertThat(created.getOwner()).isEqualTo(marked(MACHINE, CUSTOMER));
    }

    @Test
    void createTicketFromDialog_nobodySignedInWhereSignInIsRequired_marked() {
        // setup
        givenMachine(MACHINE, CUSTOMER);
        when(signInMark.isDueAt(CUSTOMER)).thenReturn(true);

        // execution
        Ticket created = service.createTicketFromDialog(nobodySignedIn);

        // verifications
        assertThat(created.getOwner()).isEqualTo(marked(MACHINE, CUSTOMER));
    }

    @Test
    void createEscalationTicket_nobodySignedInWhereSignInIsRequired_marked() {
        // setup
        givenMachine(MACHINE, CUSTOMER);
        when(signInMark.isDueAt(CUSTOMER)).thenReturn(true);

        // execution
        Ticket created = service.createEscalationTicket(nobodySignedIn, null, TITLE, DESCRIPTION);

        // verifications
        assertThat(created.getOwner()).isEqualTo(marked(MACHINE, CUSTOMER));
    }

    @Test
    void createTicketFromDialog_deviceWithoutACustomerWhereTheMspRequiresSignIn_marked() {
        // setup
        givenMachineWithoutACustomer();
        when(signInMark.isDueAt(null)).thenReturn(true);

        // execution
        Ticket created = service.createTicketFromDialog(nobodySignedIn);

        // verifications
        assertThat(created.getOwner()).isEqualTo(marked(MACHINE, null));
    }

    @Test
    void createTicketFromDialog_nobodySignedInWhereSignInIsNotRequired_markAbsent() {
        // setup
        givenMachine(MACHINE, CUSTOMER);
        lenient().when(signInMark.isDueAt(CUSTOMER)).thenReturn(false);

        // execution
        Ticket created = service.createTicketFromDialog(nobodySignedIn);

        // verifications
        assertThat(created.getOwner()).isEqualTo(new ClientTicketOwner(MACHINE, CUSTOMER));
    }

    @Test
    void createTicketFromDialog_personSignedIn_markAbsentAndRuleNotAsked() {
        // setup
        givenMachine(MACHINE, CUSTOMER);

        // execution
        Ticket created = service.createTicketFromDialog(signedIn);

        // verifications
        assertThat(created.getOwner()).isEqualTo(new ClientTicketOwner(MACHINE, CUSTOMER, PERSON_ID));
        verifyNoInteractions(signInMark);
    }

    @Test
    void createTicketFromDialog_tokenWithoutADevice_markAbsentAndRuleNotAsked() {
        // setup
        AuthPrincipal withoutADevice = agent(null, null);

        // execution
        Ticket created = service.createTicketFromDialog(withoutADevice);

        // verifications
        assertThat(created.getOwner()).isEqualTo(new ClientTicketOwner(null, null));
        verifyNoInteractions(signInMark);
    }

    @Test
    void createEscalationTicket_markedChat_markKeptAndRuleNotAskedAgain() {
        // setup
        givenMachine(CHAT_MACHINE, CHAT_CUSTOMER);
        ClientTicketOwner markedChat = marked(CHAT_MACHINE, CHAT_CUSTOMER);

        // execution
        Ticket created = service.createEscalationTicket(nobodySignedIn, markedChat, TITLE, DESCRIPTION);

        // verifications
        assertThat(created.getOwner()).isEqualTo(marked(CHAT_MACHINE, CHAT_CUSTOMER));
        verifyNoInteractions(signInMark);
    }

    @Test
    void createTicketFromDialog_markedChatOfADeviceThatIsGone_markKept() {
        // setup
        when(machineRepository.findByMachineId(CHAT_MACHINE)).thenReturn(Optional.empty());
        givenCustomer(CHAT_CUSTOMER);
        ClientTicketOwner markedChat = marked(CHAT_MACHINE, CHAT_CUSTOMER);

        // execution
        Ticket created = service.createTicketFromDialog(nobodySignedIn, markedChat);

        // verifications
        assertThat(created.getOwner()).isEqualTo(marked(CHAT_MACHINE, CHAT_CUSTOMER));
        verifyNoInteractions(signInMark);
    }

    @Test
    void createTicketFromDialog_chatOfAPersonWithNobodySignedInNow_markAbsentAndRuleNotAsked() {
        // setup
        givenMachine(CHAT_MACHINE, CHAT_CUSTOMER);
        ClientTicketOwner chatOfAPerson = new ClientTicketOwner(CHAT_MACHINE, CHAT_CUSTOMER, PERSON_ID);

        // execution
        Ticket created = service.createTicketFromDialog(nobodySignedIn, chatOfAPerson);

        // verifications
        assertThat(created.getOwner()).isEqualTo(new ClientTicketOwner(CHAT_MACHINE, CHAT_CUSTOMER, PERSON_ID));
        verifyNoInteractions(signInMark);
    }

    @Test
    void createTicket_technician_ruleNotAsked() {
        // setup
        AuthPrincipal technician = AuthPrincipal.builder().id("user-1").actorType(ActorType.ADMIN).build();
        CreateTicketInput input = CreateTicketInput.builder().title(TITLE).build();

        // execution
        Ticket created = service.createTicket(technician, input);

        // verifications
        assertThat(created.getOwner()).isEqualTo(new AdminTicketOwner("user-1"));
        verifyNoInteractions(signInMark);
    }

    @Test
    void createSystemTicket_ticketFromAnEmail_ruleNotAsked() {
        // setup
        EmailTicketOwner sender = new EmailTicketOwner("pat@acme.example");
        SystemTicketCommand command = SystemTicketCommand.builder()
                .title(TITLE)
                .owner(sender)
                .creationSource(TicketCreationSource.EMAIL)
                .build();

        // execution
        Ticket created = service.createSystemTicket(command);

        // verifications
        assertThat(created.getOwner()).isEqualTo(sender);
        verifyNoInteractions(signInMark);
    }

    private void givenMachine(String machineId, String organizationId) {
        Machine machine = new Machine();
        machine.setMachineId(machineId);
        machine.setOrganizationId(organizationId);
        when(machineRepository.findByMachineId(machineId)).thenReturn(Optional.of(machine));
        givenCustomer(organizationId);
    }

    private void givenMachineWithoutACustomer() {
        Machine machine = new Machine();
        machine.setMachineId(MACHINE);
        when(machineRepository.findByMachineId(MACHINE)).thenReturn(Optional.of(machine));
    }

    private void givenCustomer(String organizationId) {
        Organization customer = Organization.builder().organizationId(organizationId).name("Acme").build();
        when(organizationRepository.findByOrganizationId(organizationId)).thenReturn(Optional.of(customer));
    }

    private static ClientTicketOwner marked(String machineId, String organizationId) {
        ClientTicketOwner owner = new ClientTicketOwner(machineId, organizationId);
        owner.setSignInMissing(true);
        return owner;
    }

    private static AuthPrincipal agent(String machineId, String personId) {
        return AuthPrincipal.builder().machineId(machineId).personId(personId).actorType(ActorType.AGENT).build();
    }
}
