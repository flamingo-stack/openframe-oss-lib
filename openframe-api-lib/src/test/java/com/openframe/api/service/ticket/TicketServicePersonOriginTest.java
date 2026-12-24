package com.openframe.api.service.ticket;

import com.openframe.api.dto.ticket.CreateTicketInput;
import com.openframe.api.logs.CapturedLogs;
import com.openframe.api.service.AssignmentService;
import com.openframe.api.service.device.ClientOwnerScopeResolver;
import com.openframe.api.service.ticket.spi.TicketEventListener;
import com.openframe.data.document.device.Machine;
import com.openframe.data.document.organization.Organization;
import com.openframe.data.document.ticket.ClientTicketOwner;
import com.openframe.data.document.ticket.Ticket;
import com.openframe.data.document.ticket.TicketCreationSource;
import com.openframe.data.document.ticket.TicketStatusKind;
import com.openframe.data.repository.device.MachineRepository;
import com.openframe.data.repository.organization.OrganizationRepository;
import com.openframe.data.repository.ticket.TicketRepository;
import com.openframe.data.repository.user.UserRepository;
import com.openframe.security.authentication.ActorType;
import com.openframe.security.authentication.AuthPrincipal;
import org.junit.jupiter.api.AfterEach;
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
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class TicketServicePersonOriginTest {

    private static final String CALLER_MACHINE = "machine-caller";
    private static final String CALLER_CUSTOMER = "org-caller";
    private static final String CHAT_MACHINE = "machine-chat";
    private static final String CHAT_CUSTOMER = "org-chat";
    private static final String CHAT_MACHINE_CUSTOMER_NOW = "org-chat-now";
    private static final String PERSON_ID = "profile-1";
    private static final String CHAT_PERSON_ID = "profile-chat";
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

    private final AuthPrincipal signedIn = agent(PERSON_ID);
    private final AuthPrincipal nobodySignedIn = agent(null);
    private final CapturedLogs logs = CapturedLogs.of(TicketService.class);
    private final List<String> customerSeenWhenTheRequesterWasFilled = new ArrayList<>();

    @BeforeEach
    void setUp() {
        lenient().when(ticketRepository.save(any(Ticket.class))).thenAnswer(invocation -> invocation.getArgument(0));
        lenient().when(ticketNumberService.getNextTicketNumber()).thenReturn(7);
    }

    @AfterEach
    void tearDown() {
        logs.close();
    }

    @Test
    void createTicket_agentWithASignedInPerson_ownerStoresDeviceCustomerAndPerson() {
        // setup
        givenMachine(CALLER_MACHINE, CALLER_CUSTOMER);
        CreateTicketInput input = CreateTicketInput.builder().title(TITLE).build();

        // execution
        Ticket created = service.createTicket(signedIn, input);

        // verifications
        assertThat(created.getOwner()).isEqualTo(new ClientTicketOwner(CALLER_MACHINE, CALLER_CUSTOMER, PERSON_ID));
        assertThat(created.getCreationSource()).isEqualTo(TicketCreationSource.FAE_FORM);
    }

    @Test
    void createTicket_agentWithASignedInPerson_requesterFilledFromTheSignInOnceTheCustomerIsKnown() {
        // setup
        givenMachine(CALLER_MACHINE, CALLER_CUSTOMER);
        rememberTheCustomerWhenTheRequesterIsFilled();
        CreateTicketInput input = CreateTicketInput.builder().title(TITLE).build();

        // execution
        Ticket created = service.createTicket(signedIn, input);

        // verifications
        verify(ticketRequesters).fillFromSignIn(created, PERSON_ID);
        assertThat(customerSeenWhenTheRequesterWasFilled).containsExactly(CALLER_CUSTOMER);
    }

    @Test
    void createTicket_agentWithNobodySignedIn_ownerWithoutAPersonAndNoRequesterAsked() {
        // setup
        givenMachine(CALLER_MACHINE, CALLER_CUSTOMER);
        CreateTicketInput input = CreateTicketInput.builder().title(TITLE).build();

        // execution
        Ticket created = service.createTicket(nobodySignedIn, input);

        // verifications
        assertThat(created.getOwner()).isEqualTo(new ClientTicketOwner(CALLER_MACHINE, CALLER_CUSTOMER));
        verify(ticketRequesters, never()).fillFromSignIn(any(Ticket.class), any());
    }

    @Test
    void createTicketFromDialog_agentWithASignedInPerson_ownerStoresThePersonAndRequesterFilledFromTheSignIn() {
        // setup
        givenMachine(CALLER_MACHINE, CALLER_CUSTOMER);

        // execution
        Ticket created = service.createTicketFromDialog(signedIn);

        // verifications
        assertThat(created.getOwner()).isEqualTo(new ClientTicketOwner(CALLER_MACHINE, CALLER_CUSTOMER, PERSON_ID));
        verify(ticketRequesters).fillFromSignIn(created, PERSON_ID);
    }

    @Test
    void createEscalationTicket_agentWithASignedInPerson_ownerStoresThePersonAndRequesterFilledFromTheSignIn() {
        // setup
        givenMachine(CALLER_MACHINE, CALLER_CUSTOMER);

        // execution
        Ticket created = service.createEscalationTicket(signedIn, TITLE, DESCRIPTION);

        // verifications
        assertThat(created.getOwner()).isEqualTo(new ClientTicketOwner(CALLER_MACHINE, CALLER_CUSTOMER, PERSON_ID));
        verify(ticketRequesters).fillFromSignIn(created, PERSON_ID);
    }

    @Test
    void createTicketFromDialog_agentWithNobodySignedIn_ownerWithoutAPersonAndNoRequesterAsked() {
        // setup
        givenMachine(CALLER_MACHINE, CALLER_CUSTOMER);

        // execution
        Ticket created = service.createTicketFromDialog(nobodySignedIn);

        // verifications
        assertThat(created.getOwner()).isEqualTo(new ClientTicketOwner(CALLER_MACHINE, CALLER_CUSTOMER));
        verify(ticketRequesters, never()).fillFromSignIn(any(Ticket.class), any());
    }

    @Test
    void createTicketFromDialog_chatOfThePersonStartedOnAnotherDevice_ticketGetsTheChatsDeviceCustomerAndPerson() {
        // setup
        givenMachine(CHAT_MACHINE, CHAT_MACHINE_CUSTOMER_NOW);
        givenCustomer(CHAT_CUSTOMER);
        ClientTicketOwner chatOwner = new ClientTicketOwner(CHAT_MACHINE, CHAT_CUSTOMER, CHAT_PERSON_ID);

        // execution
        Ticket created = service.createTicketFromDialog(signedIn, chatOwner);

        // verifications
        assertThat(created.getOwner())
                .isEqualTo(new ClientTicketOwner(CHAT_MACHINE, CHAT_CUSTOMER, CHAT_PERSON_ID))
                .isNotSameAs(chatOwner);
        assertThat(created)
                .extracting(Ticket::getDeviceId, Ticket::getOrganizationId, Ticket::getCreationSource,
                        Ticket::getTicketNumber)
                .containsExactly(CHAT_MACHINE, CHAT_CUSTOMER, TicketCreationSource.FAE_DIALOG, 7);
        verify(ticketLifecycleService).applyInitialStatus(created, TicketStatusKind.AI_ASSISTANCE);
        verify(ticketRepository).save(created);
    }

    @Test
    void createTicketFromDialog_chatOfThePerson_requesterIsTheChatsPersonOnceTheChatsCustomerIsKnown() {
        // setup
        givenMachine(CHAT_MACHINE, CHAT_MACHINE_CUSTOMER_NOW);
        givenCustomer(CHAT_CUSTOMER);
        rememberTheCustomerWhenTheRequesterIsFilled();
        ClientTicketOwner chatOwner = new ClientTicketOwner(CHAT_MACHINE, CHAT_CUSTOMER, CHAT_PERSON_ID);

        // execution
        Ticket created = service.createTicketFromDialog(signedIn, chatOwner);

        // verifications
        verify(ticketRequesters).fillFromSignIn(created, CHAT_PERSON_ID);
        verify(ticketRequesters, never()).fillFromSignIn(created, PERSON_ID);
        assertThat(customerSeenWhenTheRequesterWasFilled).containsExactly(CHAT_CUSTOMER);
    }

    @Test
    void createTicketFromDialog_chatWithoutAPersonAndCallerSignedIn_ticketStoresNoPersonAndNoRequesterAsked() {
        // setup
        givenMachine(CHAT_MACHINE, CHAT_CUSTOMER);
        ClientTicketOwner chatOwner = new ClientTicketOwner(CHAT_MACHINE, CHAT_CUSTOMER);

        // execution
        Ticket created = service.createTicketFromDialog(signedIn, chatOwner);

        // verifications
        assertThat(created.getOwner()).isEqualTo(new ClientTicketOwner(CHAT_MACHINE, CHAT_CUSTOMER));
        verify(ticketRequesters, never()).fillFromSignIn(any(Ticket.class), any());
    }

    @Test
    void createTicketFromDialog_chatWithoutACustomerSnapshot_ticketGetsTheCustomerOfTheChatsDeviceNow() {
        // setup
        givenMachine(CHAT_MACHINE, CHAT_MACHINE_CUSTOMER_NOW);
        ClientTicketOwner chatOwner = new ClientTicketOwner(CHAT_MACHINE, null);

        // execution
        Ticket created = service.createTicketFromDialog(nobodySignedIn, chatOwner);

        // verifications
        assertThat(created.getOwner()).isEqualTo(new ClientTicketOwner(CHAT_MACHINE, CHAT_MACHINE_CUSTOMER_NOW));
        assertThat(created.getOrganizationId()).isEqualTo(CHAT_MACHINE_CUSTOMER_NOW);
    }

    @Test
    void createTicketFromDialog_noChatOwnerGiven_ticketOfTheCallersDeviceAndPerson() {
        // setup
        givenMachine(CALLER_MACHINE, CALLER_CUSTOMER);
        ClientTicketOwner noChatOwner = null;

        // execution
        Ticket created = service.createTicketFromDialog(signedIn, noChatOwner);

        // verifications
        assertThat(created.getOwner()).isEqualTo(new ClientTicketOwner(CALLER_MACHINE, CALLER_CUSTOMER, PERSON_ID));
        verify(ticketRequesters).fillFromSignIn(created, PERSON_ID);
    }

    @Test
    void createEscalationTicket_chatOfThePersonStartedOnAnotherDevice_ticketGetsTheChatsDeviceCustomerAndPerson() {
        // setup
        givenMachine(CHAT_MACHINE, CHAT_MACHINE_CUSTOMER_NOW);
        givenCustomer(CHAT_CUSTOMER);
        ClientTicketOwner chatOwner = new ClientTicketOwner(CHAT_MACHINE, CHAT_CUSTOMER, CHAT_PERSON_ID);

        // execution
        Ticket created = service.createEscalationTicket(signedIn, chatOwner, TITLE, DESCRIPTION);

        // verifications
        assertThat(created.getOwner()).isEqualTo(new ClientTicketOwner(CHAT_MACHINE, CHAT_CUSTOMER, CHAT_PERSON_ID));
        assertThat(created)
                .extracting(Ticket::getDeviceId, Ticket::getOrganizationId, Ticket::getCreationSource,
                        Ticket::getTitle, Ticket::getDescription)
                .containsExactly(CHAT_MACHINE, CHAT_CUSTOMER, TicketCreationSource.FAE_DIALOG, TITLE, DESCRIPTION);
        verify(ticketRequesters).fillFromSignIn(created, CHAT_PERSON_ID);
        verify(ticketLifecycleService).applyInitialStatus(created, TicketStatusKind.TECH_REQUIRED);
        verify(ticketRepository).save(created);
    }

    @Test
    void createEscalationTicket_noChatOwnerGiven_ticketOfTheCallersDeviceAndPerson() {
        // setup
        givenMachine(CALLER_MACHINE, CALLER_CUSTOMER);
        ClientTicketOwner noChatOwner = null;

        // execution
        Ticket created = service.createEscalationTicket(signedIn, noChatOwner, TITLE, DESCRIPTION);

        // verifications
        assertThat(created.getOwner()).isEqualTo(new ClientTicketOwner(CALLER_MACHINE, CALLER_CUSTOMER, PERSON_ID));
        assertThat(created.getTitle()).isEqualTo(TITLE);
    }

    @Test
    void createTicket_agentWithASignedInPerson_personNotLoggedAboveDebug() {
        // setup
        givenMachine(CALLER_MACHINE, CALLER_CUSTOMER);
        CreateTicketInput input = CreateTicketInput.builder().title(TITLE).build();

        // execution
        Ticket created = service.createTicket(signedIn, input);

        // verifications
        assertThat(created.getOwner()).isEqualTo(new ClientTicketOwner(CALLER_MACHINE, CALLER_CUSTOMER, PERSON_ID));
        assertThat(logs.aboveDebug()).isNotEmpty().noneMatch(line -> line.contains(PERSON_ID));
    }

    @Test
    void createEscalationTicket_chatOfThePerson_personNotLoggedAboveDebug() {
        // setup
        givenMachine(CHAT_MACHINE, CHAT_CUSTOMER);
        ClientTicketOwner chatOwner = new ClientTicketOwner(CHAT_MACHINE, CHAT_CUSTOMER, CHAT_PERSON_ID);

        // execution
        service.createEscalationTicket(signedIn, chatOwner, TITLE, DESCRIPTION);

        // verifications
        assertThat(logs.aboveDebug()).isNotEmpty().noneMatch(line -> line.contains(CHAT_PERSON_ID));
    }

    private void rememberTheCustomerWhenTheRequesterIsFilled() {
        doAnswer(invocation -> {
            Ticket ticket = invocation.getArgument(0);
            return customerSeenWhenTheRequesterWasFilled.add(ticket.getOrganizationId());
        }).when(ticketRequesters).fillFromSignIn(any(Ticket.class), anyString());
    }

    private void givenMachine(String machineId, String customerNow) {
        Machine machine = new Machine();
        machine.setMachineId(machineId);
        machine.setHostname("host-of-" + machineId);
        machine.setOrganizationId(customerNow);
        lenient().when(machineRepository.findByMachineId(machineId)).thenReturn(Optional.of(machine));
        givenCustomer(customerNow);
    }

    private void givenCustomer(String organizationId) {
        Organization organization = new Organization();
        organization.setOrganizationId(organizationId);
        organization.setName("Customer " + organizationId);
        lenient().when(organizationRepository.findByOrganizationId(organizationId))
                .thenReturn(Optional.of(organization));
    }

    private static AuthPrincipal agent(String personId) {
        return AuthPrincipal.builder()
                .id("agent-1")
                .actorType(ActorType.AGENT)
                .machineId(CALLER_MACHINE)
                .personId(personId)
                .build();
    }
}
