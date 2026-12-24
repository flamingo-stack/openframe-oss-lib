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
import com.openframe.security.authentication.SignedInPerson;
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
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class TicketOfASignedInPersonInAChatOfNobodyTest {

    private static final String CHAT_MACHINE = "machine-chat";
    private static final String CHAT_CUSTOMER = "org-chat";
    private static final String PERSON_ID = "profile-1";
    private static final AuthPrincipal PERSON_SIGNED_IN = AuthPrincipal.builder().machineId(CHAT_MACHINE)
            .actorType(ActorType.AGENT).build().withSignedInPerson(SignedInPerson.of(PERSON_ID, "session-1"));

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
        device.setOrganizationId(CHAT_CUSTOMER);
    }

    @ParameterizedTest
    @MethodSource("waysToMakeATicketFromAChat")
    void ticketOfAChat_personSignedInAndNoMarkWhereSignInIsRequired_notMarked(
            BiFunction<TicketService, ClientTicketOwner, Ticket> makeTicket) {
        // setup
        when(machineRepository.findByMachineId(CHAT_MACHINE)).thenReturn(Optional.of(device));
        stubCustomerAndRequiredSignIn();
        ClientTicketOwner chatOwner = new ClientTicketOwner(CHAT_MACHINE, CHAT_CUSTOMER);

        // execution
        Ticket created = makeTicket.apply(service, chatOwner);

        // verifications
        assertThat(created.getOwner()).isEqualTo(new ClientTicketOwner(CHAT_MACHINE, CHAT_CUSTOMER));
    }

    @ParameterizedTest
    @MethodSource("waysToMakeATicketFromAChat")
    void ticketOfAChat_personSignedInAndNoMarkOnADeviceThatIsGone_notMarked(
            BiFunction<TicketService, ClientTicketOwner, Ticket> makeTicket) {
        // setup
        when(machineRepository.findByMachineId(CHAT_MACHINE)).thenReturn(Optional.empty());
        stubCustomerAndRequiredSignIn();
        ClientTicketOwner chatOwner = new ClientTicketOwner(CHAT_MACHINE, CHAT_CUSTOMER);

        // execution
        Ticket created = makeTicket.apply(service, chatOwner);

        // verifications
        assertThat(created.getOwner()).isEqualTo(new ClientTicketOwner(CHAT_MACHINE, CHAT_CUSTOMER));
    }

    @ParameterizedTest
    @MethodSource("waysToMakeATicketFromAChat")
    void ticketOfAChat_personSignedInSinceTheChatWasMarked_markKept(
            BiFunction<TicketService, ClientTicketOwner, Ticket> makeTicket) {
        // setup
        when(machineRepository.findByMachineId(CHAT_MACHINE)).thenReturn(Optional.of(device));
        stubCustomerAndRequiredSignIn();
        ClientTicketOwner chatOwner = marked();

        // execution
        Ticket created = makeTicket.apply(service, chatOwner);

        // verifications
        assertThat(created.getOwner()).isEqualTo(marked());
    }

    private static Stream<Named<BiFunction<TicketService, ClientTicketOwner, Ticket>>> waysToMakeATicketFromAChat() {
        return Stream.of(
                Named.of("first message", (tickets, chatOwner) ->
                        tickets.createTicketFromDialog(PERSON_SIGNED_IN, chatOwner)),
                Named.of("escalation", (tickets, chatOwner) ->
                        tickets.createEscalationTicket(PERSON_SIGNED_IN, chatOwner,
                                "Printer is offline", "Since noon")));
    }

    private void stubCustomerAndRequiredSignIn() {
        Organization customer = Organization.builder().organizationId(CHAT_CUSTOMER).name("Acme").build();
        when(organizationRepository.findByOrganizationId(CHAT_CUSTOMER)).thenReturn(Optional.of(customer));
        when(ticketRepository.save(any(Ticket.class))).thenAnswer(invocation -> invocation.getArgument(0));
        lenient().when(signInRequirement.isRequiredAt(CHAT_CUSTOMER)).thenReturn(true);
        beans.addBean("signInRequirement", signInRequirement);
    }

    private static ClientTicketOwner marked() {
        ClientTicketOwner owner = new ClientTicketOwner(CHAT_MACHINE, CHAT_CUSTOMER);
        owner.setSignInMissing(true);
        return owner;
    }
}
