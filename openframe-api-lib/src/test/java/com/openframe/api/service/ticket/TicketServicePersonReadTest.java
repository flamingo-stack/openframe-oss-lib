package com.openframe.api.service.ticket;

import com.openframe.api.service.AssignmentService;
import com.openframe.api.service.device.ClientOwnerScopeResolver;
import com.openframe.data.document.ticket.AdminTicketOwner;
import com.openframe.data.document.ticket.ClientTicketOwner;
import com.openframe.data.document.ticket.RequesterPerson;
import com.openframe.data.document.ticket.RequesterSource;
import com.openframe.data.document.ticket.Ticket;
import com.openframe.data.document.ticket.TicketCreationSource;
import com.openframe.data.document.ticket.TicketOwner;
import com.openframe.data.model.ClientOwnerScope;
import com.openframe.data.repository.device.MachineRepository;
import com.openframe.data.repository.organization.OrganizationRepository;
import com.openframe.data.repository.ticket.TicketRepository;
import com.openframe.data.repository.user.UserRepository;
import com.openframe.security.authentication.ActorType;
import com.openframe.security.authentication.AuthPrincipal;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.mongodb.core.query.Query;

import java.time.Instant;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class TicketServicePersonReadTest {

    private static final String TICKET_ID = "t-1";
    private static final int TICKET_NUMBER = 7;
    private static final String MACHINE = "machine-1";
    private static final String OTHER_MACHINE = "machine-2";
    private static final String CUSTOMER = "org-b";
    private static final String OTHER_CUSTOMER = "org-a";
    private static final String PERSON = "profile-1";
    private static final String OTHER_PERSON = "profile-2";
    private static final Instant ASSIGNED_AT = Instant.parse("2026-10-20T10:00:00Z");
    private static final AuthPrincipal AGENT =
            AuthPrincipal.builder().machineId(MACHINE).actorType(ActorType.AGENT).build();
    private static final ClientOwnerScope NOBODY_SIGNED_IN = new ClientOwnerScope(MACHINE, CUSTOMER, ASSIGNED_AT);
    private static final ClientOwnerScope PERSON_SIGNED_IN = NOBODY_SIGNED_IN.withPerson(PERSON);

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

    @InjectMocks private TicketService service;

    @Test
    void getTicket_ticketOfTheSignedInPersonMadeOnAnotherDeviceAtAnotherCustomer_found() {
        // setup
        Ticket ticket = ticketOf(new ClientTicketOwner(OTHER_MACHINE, OTHER_CUSTOMER, PERSON));
        givenScope(PERSON_SIGNED_IN);
        when(ticketRepository.findById(TICKET_ID)).thenReturn(Optional.of(ticket));

        // execution
        Optional<Ticket> found = service.getTicket(AGENT, TICKET_ID);

        // verifications
        assertThat(found).contains(ticket);
    }

    @Test
    void getTicketByNumber_ticketOfTheSignedInPersonMadeOnAnotherDeviceAtAnotherCustomer_found() {
        // setup
        Ticket ticket = ticketOf(new ClientTicketOwner(OTHER_MACHINE, OTHER_CUSTOMER, PERSON));
        givenScope(PERSON_SIGNED_IN);
        when(ticketRepository.findByTicketNumber(TICKET_NUMBER)).thenReturn(Optional.of(ticket));

        // execution
        Optional<Ticket> found = service.getTicketByNumber(AGENT, TICKET_NUMBER);

        // verifications
        assertThat(found).contains(ticket);
    }

    @Test
    void getTicket_ticketOfAnotherPersonMadeOnThisDevice_notFound() {
        // setup
        Ticket ticket = ticketOf(new ClientTicketOwner(MACHINE, CUSTOMER, OTHER_PERSON));
        givenScope(PERSON_SIGNED_IN);
        when(ticketRepository.findById(TICKET_ID)).thenReturn(Optional.of(ticket));

        // execution
        Optional<Ticket> found = service.getTicket(AGENT, TICKET_ID);

        // verifications
        assertThat(found).isEmpty();
    }

    @Test
    void getTicketByNumber_ticketOfAnotherPersonMadeOnThisDevice_notFound() {
        // setup
        Ticket ticket = ticketOf(new ClientTicketOwner(MACHINE, CUSTOMER, OTHER_PERSON));
        givenScope(PERSON_SIGNED_IN);
        when(ticketRepository.findByTicketNumber(TICKET_NUMBER)).thenReturn(Optional.of(ticket));

        // execution
        Optional<Ticket> found = service.getTicketByNumber(AGENT, TICKET_NUMBER);

        // verifications
        assertThat(found).isEmpty();
    }

    @Test
    void getTicket_ticketOfAPersonOnThisDeviceAndNobodySignedIn_notFound() {
        // setup
        Ticket ticket = ticketOf(new ClientTicketOwner(MACHINE, CUSTOMER, PERSON));
        givenScope(NOBODY_SIGNED_IN);
        when(ticketRepository.findById(TICKET_ID)).thenReturn(Optional.of(ticket));

        // execution
        Optional<Ticket> found = service.getTicket(AGENT, TICKET_ID);

        // verifications
        assertThat(found).isEmpty();
    }

    @Test
    void getTicketByNumber_ticketOfAPersonOnThisDeviceAndNobodySignedIn_notFound() {
        // setup
        Ticket ticket = ticketOf(new ClientTicketOwner(MACHINE, CUSTOMER, PERSON));
        givenScope(NOBODY_SIGNED_IN);
        when(ticketRepository.findByTicketNumber(TICKET_NUMBER)).thenReturn(Optional.of(ticket));

        // execution
        Optional<Ticket> found = service.getTicketByNumber(AGENT, TICKET_NUMBER);

        // verifications
        assertThat(found).isEmpty();
    }

    @Test
    void findByIdOrNumber_ticketOfAPersonOnThisDeviceAndNobodySignedIn_notFound() {
        // setup
        Ticket ticket = ticketOf(new ClientTicketOwner(MACHINE, CUSTOMER, PERSON));
        givenScope(NOBODY_SIGNED_IN);
        when(ticketRepository.findById(TICKET_ID)).thenReturn(Optional.of(ticket));

        // execution
        Optional<Ticket> found = service.findByIdOrNumber(AGENT, TICKET_ID, null);

        // verifications
        assertThat(found).isEmpty();
    }

    @ParameterizedTest
    @EnumSource(RequesterSource.class)
    void getTicket_ticketOfAnotherDeviceWhoseRequesterIsTheSignedInPerson_notFound(RequesterSource source) {
        // setup
        Ticket ticket = ticketOf(new ClientTicketOwner(OTHER_MACHINE, CUSTOMER));
        ticket.setRequesterPerson(RequesterPerson.of(PERSON, source));
        givenScope(PERSON_SIGNED_IN);
        when(ticketRepository.findById(TICKET_ID)).thenReturn(Optional.of(ticket));

        // execution
        Optional<Ticket> found = service.getTicket(AGENT, TICKET_ID);

        // verifications
        assertThat(found).isEmpty();
    }

    @ParameterizedTest
    @EnumSource(RequesterSource.class)
    void getTicketByNumber_technicianTicketWhoseRequesterIsTheSignedInPerson_notFound(RequesterSource source) {
        // setup
        Ticket ticket = ticketOf(new AdminTicketOwner("admin-1"));
        ticket.setRequesterPerson(RequesterPerson.of(PERSON, source));
        givenScope(PERSON_SIGNED_IN);
        when(ticketRepository.findByTicketNumber(TICKET_NUMBER)).thenReturn(Optional.of(ticket));

        // execution
        Optional<Ticket> found = service.getTicketByNumber(AGENT, TICKET_NUMBER);

        // verifications
        assertThat(found).isEmpty();
    }

    @Test
    void getTicket_ticketOfThisDeviceWithoutAPersonWhileSomebodyIsSignedIn_foundAsToday() {
        // setup
        Ticket ticket = ticketOf(new ClientTicketOwner(MACHINE, CUSTOMER));
        givenScope(PERSON_SIGNED_IN);
        when(ticketRepository.findById(TICKET_ID)).thenReturn(Optional.of(ticket));

        // execution
        Optional<Ticket> found = service.getTicket(AGENT, TICKET_ID);

        // verifications
        assertThat(found).contains(ticket);
    }

    @Test
    void getTicketsByPosition_agentWithASignedInPerson_listQueryBuiltForTheScopeThatCarriesThePerson() {
        // setup
        Query query = new Query();
        givenScope(PERSON_SIGNED_IN);
        when(ticketRepository.buildTicketQuery(any(), any(), any(), eq(PERSON_SIGNED_IN))).thenReturn(query);
        when(ticketRepository.getDefaultSortField()).thenReturn("id");

        // execution
        service.getTicketsByPosition(AGENT, null, null, null, null);

        // verifications
        verify(ticketRepository).countTickets(query);
    }

    private void givenScope(ClientOwnerScope scope) {
        when(clientOwnerScopeResolver.isOwnerScoped(AGENT)).thenReturn(true);
        when(clientOwnerScopeResolver.scopeOf(AGENT)).thenReturn(scope);
    }

    private static Ticket ticketOf(TicketOwner owner) {
        return Ticket.builder()
                .id(TICKET_ID)
                .ticketNumber(TICKET_NUMBER)
                .title("Printer offline")
                .creationSource(TicketCreationSource.FAE_DIALOG)
                .owner(owner)
                .createdAt(ASSIGNED_AT.plusSeconds(3600))
                .build();
    }
}
