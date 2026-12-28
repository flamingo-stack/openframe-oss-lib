package com.openframe.api.service.ticket;

import com.openframe.api.dto.ticket.CreateTicketInput;
import com.openframe.api.dto.ticket.SystemTicketCommand;
import com.openframe.api.exception.ticket.TicketExternalRefConflictException;
import com.openframe.api.service.ApiAudit;
import com.openframe.api.service.AssignmentService;
import com.openframe.api.service.device.ClientOwnerScopeResolver;
import com.openframe.api.service.ticket.spi.TicketEventListener;
import com.openframe.api.service.ticket.spi.TicketWriteInterceptor;
import com.openframe.data.document.device.Machine;
import com.openframe.data.document.ticket.EmailTicketOwner;
import com.openframe.data.document.ticket.Ticket;
import com.openframe.data.document.ticket.TicketCreationSource;
import com.openframe.data.document.ticket.TicketExternalRef;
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
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.dao.DuplicateKeyException;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class TicketServiceWriteInterceptorTest {

    private static final String MACHINE_ID = "machine-1";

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
    @Mock private TicketEventListener listener;
    @Mock private ApiAudit apiAudit;
    @Mock private TicketRequesters ticketRequesters;
    @Mock private SignInMark signInMark;

    private final AuthPrincipal admin = AuthPrincipal.builder().id("admin-1").actorType(ActorType.ADMIN).build();
    private final AuthPrincipal device =
            AuthPrincipal.builder().id("agent").machineId(MACHINE_ID).actorType(ActorType.AGENT).build();
    private final RecordingInterceptor interceptor = new RecordingInterceptor();

    private TicketService service;

    @BeforeEach
    void setUp() {
        service = new TicketService(ticketRepository, ticketNumberService, ticketTagService, ticketIdsForFilter,
                ticketQueryFilterMapper, machineRepository, organizationRepository, userRepository, assignmentService,
                ticketLifecycleService, ticketResolverStamp, clientOwnerScopeResolver, List.of(listener), apiAudit,
                ticketRequesters, signInMark);
        service.setWriteInterceptor(interceptor);
        Machine machine = new Machine();
        machine.setMachineId(MACHINE_ID);
        when(machineRepository.findByMachineId(MACHINE_ID)).thenReturn(Optional.of(machine));
        when(ticketNumberService.getNextTicketNumber()).thenReturn(7);
        when(ticketRepository.save(any(Ticket.class))).thenAnswer(call -> {
            assertThat(interceptor.running).as("the save runs inside the interceptor").isTrue();
            return call.getArgument(0);
        });
    }

    @Test
    void createTicket_byATechnician_savedInsideTheInterceptorWithTheCaller() {
        Ticket created = service.createTicket(admin, CreateTicketInput.builder().title("Printer").build());

        assertThat(interceptor.creators).containsExactly(admin);
        assertThat(interceptor.written).containsExactly(created);
    }

    @Test
    void createTicketFromDialog_savedInsideTheInterceptorWithTheCaller() {
        Ticket created = service.createTicketFromDialog(device);

        assertThat(interceptor.creators).containsExactly(device);
        assertThat(interceptor.written).containsExactly(created);
    }

    @Test
    void createEscalationTicket_savedInsideTheInterceptorWithTheCaller() {
        Ticket created = service.createEscalationTicket(device, null, "Printer", "It is offline");

        assertThat(interceptor.creators).containsExactly(device);
        assertThat(interceptor.written).containsExactly(created);
    }

    @Test
    void createSystemTicket_savedInsideTheInterceptorWithoutACaller() {
        SystemTicketCommand command = SystemTicketCommand.builder()
                .creationSource(TicketCreationSource.EMAIL)
                .owner(new EmailTicketOwner("ada@contoso.example"))
                .title("Printer")
                .build();

        Ticket created = service.createSystemTicket(command);

        assertThat(interceptor.creators).hasSize(1).containsOnlyNulls();
        assertThat(interceptor.written).containsExactly(created);
    }

    @Test
    void createTicket_interceptorFails_noListenerHearsOfTheTicket() {
        interceptor.failure = new IllegalStateException("event not written");

        assertThatThrownBy(() -> service.createTicket(admin, CreateTicketInput.builder().title("Printer").build()))
                .isSameAs(interceptor.failure);
        verifyNoInteractions(listener);
    }

    @Test
    void createTicket_referenceTakenMeanwhile_conflictNamesTheHolder() {
        TicketExternalRef ref = new TicketExternalRef("halo", "48213", null);
        interceptor.failure = new DuplicateKeyException("tenant_external_ref");
        when(ticketRepository.findByExternalRefSystemAndExternalRefExternalId("halo", "48213"))
                .thenReturn(Optional.empty(), Optional.of(Ticket.builder().id("holder").build()));

        assertThatThrownBy(() -> service.createTicket(admin,
                CreateTicketInput.builder().title("Printer").externalRef(ref).build()))
                .isInstanceOfSatisfying(TicketExternalRefConflictException.class,
                        conflict -> assertThat(conflict.getTicketId()).isEqualTo("holder"));
    }

    private static class RecordingInterceptor implements TicketWriteInterceptor {

        private final List<AuthPrincipal> creators = new ArrayList<>();
        private final List<Ticket> written = new ArrayList<>();
        private boolean running;
        private RuntimeException failure;

        @Override
        public Ticket onCreate(AuthPrincipal principal, Supplier<Ticket> write) {
            creators.add(principal);
            running = true;
            Ticket ticket = write.get();
            running = false;
            if (failure != null) {
                throw failure;
            }
            written.add(ticket);
            return ticket;
        }
    }
}
