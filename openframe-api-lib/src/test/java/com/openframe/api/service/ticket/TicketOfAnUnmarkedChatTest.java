package com.openframe.api.service.ticket;

import com.openframe.api.service.AssignmentService;
import com.openframe.api.service.device.ClientOwnerScopeResolver;
import com.openframe.api.service.ticket.spi.SignInRequirement;
import com.openframe.api.service.ticket.spi.TicketEventListener;
import com.openframe.data.document.device.Machine;
import com.openframe.data.document.organization.Organization;
import com.openframe.data.document.ticket.ClientTicketOwner;
import com.openframe.data.document.ticket.Ticket;
import com.openframe.data.repository.device.MachineRepository;
import com.openframe.data.repository.organization.OrganizationRepository;
import com.openframe.data.repository.ticket.TicketRepository;
import com.openframe.data.repository.user.UserRepository;
import com.openframe.security.authentication.ActorType;
import com.openframe.security.authentication.AuthPrincipal;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Named;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Spy;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.beans.factory.support.StaticListableBeanFactory;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.BiFunction;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class TicketOfAnUnmarkedChatTest {

    private static final String CHAT_MACHINE = "machine-chat";
    private static final String CHAT_CUSTOMER = "org-chat";
    private static final String CUSTOMER_NOW = "org-now";
    private static final String PERSON_ID = "profile-1";
    private static final AuthPrincipal NOBODY_SIGNED_IN = AuthPrincipal.builder().machineId(CHAT_MACHINE)
            .actorType(ActorType.AGENT).build();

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
    @Mock private SignInRequirement signInRequirement;

    private final StaticListableBeanFactory beans = new StaticListableBeanFactory();

    @Spy private SignInMark signInMark = new SignInMark(beans.getBeanProvider(SignInRequirement.class));
    @Spy private List<TicketEventListener> listeners = new ArrayList<>();

    @InjectMocks private TicketService service;

    private Machine device;

    @BeforeEach
    void setUp() {
        device = new Machine();
        device.setMachineId(CHAT_MACHINE);
        device.setOrganizationId(CUSTOMER_NOW);
    }

    @ParameterizedTest
    @MethodSource("waysToMakeATicketFromAChat")
    void ticketOfAChat_nobodyStoredAndNoMarkWhereSignInIsRequired_marked(
            BiFunction<TicketService, ClientTicketOwner, Ticket> makeTicket) {
        // setup
        stubDeviceAndCustomer(CHAT_CUSTOMER);
        serviceWithSignIn();
        when(signInRequirement.isRequiredAt(CHAT_CUSTOMER)).thenReturn(true);
        ClientTicketOwner chatOwner = new ClientTicketOwner(CHAT_MACHINE, CHAT_CUSTOMER);

        // execution
        Ticket created = makeTicket.apply(service, chatOwner);

        // verifications
        assertThat(created.getOwner()).isEqualTo(marked(CHAT_CUSTOMER));
    }

    @ParameterizedTest
    @MethodSource("waysToMakeATicketFromAChat")
    void ticketOfAChat_nobodyStoredAndNoMarkOnADeviceThatIsGone_marked(
            BiFunction<TicketService, ClientTicketOwner, Ticket> makeTicket) {
        // setup
        when(machineRepository.findByMachineId(CHAT_MACHINE)).thenReturn(Optional.empty());
        stubCustomer(CHAT_CUSTOMER);
        serviceWithSignIn();
        when(signInRequirement.isRequiredAt(CHAT_CUSTOMER)).thenReturn(true);
        ClientTicketOwner chatOwner = new ClientTicketOwner(CHAT_MACHINE, CHAT_CUSTOMER);

        // execution
        Ticket created = makeTicket.apply(service, chatOwner);

        // verifications
        assertThat(created.getOwner()).isEqualTo(marked(CHAT_CUSTOMER));
    }

    @ParameterizedTest
    @MethodSource("waysToMakeATicketFromAChat")
    void ticketOfAChat_chatWithoutACustomer_ruleOfTheTicketsCustomerDecides(
            BiFunction<TicketService, ClientTicketOwner, Ticket> makeTicket) {
        // setup
        stubDeviceAndCustomer(CUSTOMER_NOW);
        serviceWithSignIn();
        when(signInRequirement.isRequiredAt(CUSTOMER_NOW)).thenReturn(true);
        ClientTicketOwner chatOwner = new ClientTicketOwner(CHAT_MACHINE, null);

        // execution
        Ticket created = makeTicket.apply(service, chatOwner);

        // verifications
        assertThat(created.getOwner()).isEqualTo(marked(CUSTOMER_NOW));
    }

    @ParameterizedTest
    @MethodSource("waysToMakeATicketFromAChat")
    void ticketOfAChat_nobodyStoredWhereSignInIsNotRequired_notMarked(
            BiFunction<TicketService, ClientTicketOwner, Ticket> makeTicket) {
        // setup
        stubDeviceAndCustomer(CHAT_CUSTOMER);
        serviceWithSignIn();
        ClientTicketOwner chatOwner = new ClientTicketOwner(CHAT_MACHINE, CHAT_CUSTOMER);

        // execution
        Ticket created = makeTicket.apply(service, chatOwner);

        // verifications
        assertThat(created.getOwner()).isEqualTo(new ClientTicketOwner(CHAT_MACHINE, CHAT_CUSTOMER));
    }

    @ParameterizedTest
    @MethodSource("waysToMakeATicketFromAChat")
    void ticketOfAChat_chatOfAPerson_notMarkedAndRuleNotAsked(
            BiFunction<TicketService, ClientTicketOwner, Ticket> makeTicket) {
        // setup
        stubDeviceAndCustomer(CHAT_CUSTOMER);
        serviceWithSignIn();
        ClientTicketOwner chatOwner = new ClientTicketOwner(CHAT_MACHINE, CHAT_CUSTOMER, PERSON_ID);

        // execution
        Ticket created = makeTicket.apply(service, chatOwner);

        // verifications
        assertThat(created.getOwner()).isEqualTo(new ClientTicketOwner(CHAT_MACHINE, CHAT_CUSTOMER, PERSON_ID));
        verifyNoInteractions(signInRequirement);
    }

    @ParameterizedTest
    @MethodSource("waysToMakeATicketFromAChat")
    void ticketOfAChat_markedChat_markKeptAndRuleNotAsked(
            BiFunction<TicketService, ClientTicketOwner, Ticket> makeTicket) {
        // setup
        stubDeviceAndCustomer(CHAT_CUSTOMER);
        serviceWithSignIn();
        ClientTicketOwner chatOwner = marked(CHAT_CUSTOMER);

        // execution
        Ticket created = makeTicket.apply(service, chatOwner);

        // verifications
        assertThat(created.getOwner()).isEqualTo(marked(CHAT_CUSTOMER));
        verifyNoInteractions(signInRequirement);
    }

    @ParameterizedTest
    @MethodSource("waysToMakeATicketFromAChat")
    void ticketOfAChat_ruleCannotBeRead_storedWithoutTheMark(
            BiFunction<TicketService, ClientTicketOwner, Ticket> makeTicket) {
        // setup
        stubDeviceAndCustomer(CHAT_CUSTOMER);
        serviceWithSignIn();
        when(signInRequirement.isRequiredAt(CHAT_CUSTOMER)).thenThrow(new IllegalStateException("mongo is away"));
        ClientTicketOwner chatOwner = new ClientTicketOwner(CHAT_MACHINE, CHAT_CUSTOMER);

        // execution
        Ticket created = makeTicket.apply(service, chatOwner);

        // verifications
        assertThat(created.getOwner()).isEqualTo(new ClientTicketOwner(CHAT_MACHINE, CHAT_CUSTOMER));
    }

    @ParameterizedTest
    @MethodSource("waysToMakeATicketFromAChat")
    void ticketOfAChat_signInFlagAbsent_notMarked(BiFunction<TicketService, ClientTicketOwner, Ticket> makeTicket) {
        // setup
        stubDeviceAndCustomer(CHAT_CUSTOMER);
        ClientTicketOwner chatOwner = new ClientTicketOwner(CHAT_MACHINE, CHAT_CUSTOMER);

        // execution
        Ticket created = makeTicket.apply(service, chatOwner);

        // verifications
        assertThat(created.getOwner()).isEqualTo(new ClientTicketOwner(CHAT_MACHINE, CHAT_CUSTOMER));
    }

    private static Stream<Named<BiFunction<TicketService, ClientTicketOwner, Ticket>>> waysToMakeATicketFromAChat() {
        return Stream.of(
                Named.of("first message", (tickets, chatOwner) ->
                        tickets.createTicketFromDialog(NOBODY_SIGNED_IN, chatOwner)),
                Named.of("escalation", (tickets, chatOwner) ->
                        tickets.createEscalationTicket(NOBODY_SIGNED_IN, chatOwner, "Printer is offline", "Since noon")));
    }

    private void serviceWithSignIn() {
        beans.addBean("signInRequirement", signInRequirement);
    }

    private void stubDeviceAndCustomer(String organizationId) {
        when(machineRepository.findByMachineId(CHAT_MACHINE)).thenReturn(Optional.of(device));
        stubCustomer(organizationId);
    }

    private void stubCustomer(String organizationId) {
        Organization customer = Organization.builder().organizationId(organizationId).name("Acme").build();
        when(organizationRepository.findByOrganizationId(organizationId)).thenReturn(Optional.of(customer));
        when(ticketRepository.save(any(Ticket.class))).thenAnswer(invocation -> invocation.getArgument(0));
    }

    private static ClientTicketOwner marked(String organizationId) {
        ClientTicketOwner owner = new ClientTicketOwner(CHAT_MACHINE, organizationId);
        owner.setSignInMissing(true);
        return owner;
    }
}
