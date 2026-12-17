package com.openframe.api.service.ticket;

import com.openframe.api.dto.ticket.CreateTicketInput;
import com.openframe.api.dto.ticket.TicketFilterInput;
import com.openframe.api.exception.ticket.TicketExternalRefConflictException;
import com.openframe.api.exception.ticket.TicketNotFoundException;
import com.openframe.api.service.AssignmentService;
import com.openframe.api.service.device.ClientOwnerScopeResolver;
import com.openframe.audit.AuditRecorder;
import com.openframe.audit.AuditedMethodRunner;
import com.openframe.core.exception.ForbiddenException;
import com.openframe.data.document.ticket.Ticket;
import com.openframe.data.document.ticket.TicketExternalRef;
import com.openframe.data.document.ticket.filter.TicketQueryFilter;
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
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.mongodb.core.query.Query;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class TicketServiceExternalRefTest {

    private static final String TICKET_ID = "t-1";
    private static final String OTHER_ID = "t-2";
    private static final TicketExternalRef REF = new TicketExternalRef("halo", "48213", "https://psa.example/t/48213");

    @Mock private TicketRepository ticketRepository;
    @Mock private TicketNumberService ticketNumberService;
    @Mock private TicketTagService ticketTagService;
    @Mock private TicketIdsForFilter ticketIdsForFilter;
    @Mock private TicketStalenessResolver ticketStalenessResolver;
    @Mock private MachineRepository machineRepository;
    @Mock private OrganizationRepository organizationRepository;
    @Mock private UserRepository userRepository;
    @Mock private AssignmentService assignmentService;
    @Mock private TicketLifecycleService ticketLifecycleService;
    @Mock private TicketResolverStamp ticketResolverStamp;
    @Mock private ClientOwnerScopeResolver clientOwnerScopeResolver;
    @Mock private AuditedMethodRunner auditedMethodRunner;
    @Mock private AuditRecorder auditRecorder;
    @Mock private TicketRequesters ticketRequesters;
    @Mock private TicketRequesterReader ticketRequesterReader;

    private final AuthPrincipal admin = AuthPrincipal.builder().id("admin-1").actorType(ActorType.ADMIN).build();

    private TicketService service;

    @BeforeEach
    void setUp() {
        service = new TicketService(ticketRepository, ticketNumberService, ticketTagService, ticketIdsForFilter,
                new TicketQueryFilterMapper(ticketStalenessResolver, ticketRequesterReader), machineRepository,
                organizationRepository, userRepository, assignmentService, ticketLifecycleService,
                ticketResolverStamp, clientOwnerScopeResolver, List.of(), auditedMethodRunner,
                auditRecorder, ticketRequesters);
        when(ticketRepository.save(any(Ticket.class))).thenAnswer(invocation -> invocation.getArgument(0));
        when(ticketNumberService.getNextTicketNumber()).thenReturn(7);
        when(ticketRepository.findByExternalRefSystemAndExternalRefExternalId(any(), any())).thenReturn(Optional.empty());
    }

    @Test
    void create_withExternalRef_storedOnTicket() {
        // execution
        service.createTicket(admin, CreateTicketInput.builder().title("Printer").externalRef(REF).build());

        // verifications
        assertThat(savedTicket().getExternalRef()).isEqualTo(REF);
    }

    @Test
    void create_withoutExternalRef_noLookupAndNoRef() {
        // execution
        service.createTicket(admin, CreateTicketInput.builder().title("Printer").build());

        // verifications
        assertThat(savedTicket().getExternalRef()).isNull();
        verify(ticketRepository, never()).findByExternalRefSystemAndExternalRefExternalId(any(), any());
    }

    @Test
    void create_refHeldByOtherTicket_conflictWithItsId() {
        // setup
        givenRefHeldBy(OTHER_ID);

        // execution + verifications
        assertThatThrownBy(() -> service.createTicket(admin,
                CreateTicketInput.builder().title("Printer").externalRef(REF).build()))
                .isInstanceOfSatisfying(TicketExternalRefConflictException.class,
                        conflict -> assertThat(conflict.getTicketId()).isEqualTo(OTHER_ID))
                .hasMessageContaining(OTHER_ID);
        verify(ticketRepository, never()).save(any());
    }

    // Two requests with the same reference can both pass the lookup; the unique index stops the second one.
    @Test
    void create_refTakenConcurrently_conflictWithTheWinnersId() {
        // setup
        when(ticketRepository.save(any(Ticket.class))).thenThrow(new DuplicateKeyException("tenant_external_ref"));
        when(ticketRepository.findByExternalRefSystemAndExternalRefExternalId("halo", "48213"))
                .thenReturn(Optional.empty(), Optional.of(Ticket.builder().id(OTHER_ID).externalRef(REF).build()));

        // execution + verifications
        assertThatThrownBy(() -> service.createTicket(admin,
                CreateTicketInput.builder().title("Printer").externalRef(REF).build()))
                .isInstanceOfSatisfying(TicketExternalRefConflictException.class,
                        conflict -> assertThat(conflict.getTicketId()).isEqualTo(OTHER_ID));
    }

    @Test
    void setExternalRef_setsAndReplaces() {
        // setup
        TicketExternalRef old = new TicketExternalRef("halo", "100", null);
        givenTicket(Ticket.builder().id(TICKET_ID).externalRef(old).build());

        // execution
        Ticket result = service.setExternalRef(admin, TICKET_ID, REF);

        // verifications
        assertThat(result.getExternalRef()).isEqualTo(REF);
        assertThat(savedTicket().getExternalRef()).isEqualTo(REF);
    }

    @Test
    void setExternalRef_sameRefSameTicket_noop() {
        // setup
        Ticket ticket = Ticket.builder().id(TICKET_ID).externalRef(REF).build();
        givenTicket(ticket);
        when(ticketRepository.findByExternalRefSystemAndExternalRefExternalId("halo", "48213"))
                .thenReturn(Optional.of(ticket));

        // execution
        Ticket result = service.setExternalRef(admin, TICKET_ID,
                new TicketExternalRef("halo", "48213", "https://psa.example/t/48213"));

        // verifications
        assertThat(result).isSameAs(ticket);
        verify(ticketRepository, never()).save(any());
    }

    @Test
    void setExternalRef_heldByOther_conflict() {
        // setup
        givenTicket(Ticket.builder().id(TICKET_ID).build());
        givenRefHeldBy(OTHER_ID);

        // execution + verifications
        assertThatThrownBy(() -> service.setExternalRef(admin, TICKET_ID, REF))
                .isInstanceOfSatisfying(TicketExternalRefConflictException.class,
                        conflict -> assertThat(conflict.getTicketId()).isEqualTo(OTHER_ID));
        verify(ticketRepository, never()).save(any());
    }

    @Test
    void setExternalRef_unknownTicket_notFound() {
        // setup
        when(ticketRepository.findById("missing")).thenReturn(Optional.empty());

        // execution + verifications
        assertThatThrownBy(() -> service.setExternalRef(admin, "missing", REF))
                .isInstanceOf(TicketNotFoundException.class);
        verify(ticketRepository, never()).save(any());
    }

    @Test
    void clearExternalRef_removesIt() {
        // setup
        givenTicket(Ticket.builder().id(TICKET_ID).externalRef(REF).build());

        // execution
        Ticket result = service.clearExternalRef(admin, TICKET_ID);

        // verifications
        assertThat(result.getExternalRef()).isNull();
        assertThat(savedTicket().getExternalRef()).isNull();
    }

    @Test
    void clearExternalRef_unknownTicket_notFound() {
        // setup
        when(ticketRepository.findById("missing")).thenReturn(Optional.empty());

        // execution + verifications
        assertThatThrownBy(() -> service.clearExternalRef(admin, "missing"))
                .isInstanceOf(TicketNotFoundException.class);
    }

    @Test
    void setExternalRef_sameRefNewUrlSameTicket_updatesWithoutConflict() {
        // setup
        Ticket ticket = Ticket.builder().id(TICKET_ID).externalRef(new TicketExternalRef("halo", "48213", null)).build();
        givenTicket(ticket);
        when(ticketRepository.findByExternalRefSystemAndExternalRefExternalId("halo", "48213"))
                .thenReturn(Optional.of(ticket));

        // execution
        Ticket result = service.setExternalRef(admin, TICKET_ID, REF);

        // verifications
        assertThat(result.getExternalRef()).isEqualTo(REF);
        assertThat(savedTicket().getExternalRef().getUrl()).isEqualTo("https://psa.example/t/48213");
    }

    // A duplicate on another unique index (e.g. the ticket number) must not turn into an external-ref conflict.
    @Test
    void setExternalRef_duplicateKeyWithoutRefHolder_rethrowsOriginal() {
        // setup
        givenTicket(Ticket.builder().id(TICKET_ID).build());
        DuplicateKeyException duplicate = new DuplicateKeyException("tenant_ticket_number");
        when(ticketRepository.save(any(Ticket.class))).thenThrow(duplicate);

        // execution + verifications
        assertThatThrownBy(() -> service.setExternalRef(admin, TICKET_ID, REF)).isSameAs(duplicate);
    }

    @Test
    void setExternalRef_byNonAdmin_forbidden() {
        // setup
        givenTicket(Ticket.builder().id(TICKET_ID).build());

        // execution + verifications
        assertThatThrownBy(() -> service.setExternalRef(agent(), TICKET_ID, REF))
                .isInstanceOf(ForbiddenException.class);
        verify(ticketRepository, never()).save(any());
    }

    @Test
    void clearExternalRef_noRef_returnsTicketWithoutSave() {
        // setup
        Ticket ticket = Ticket.builder().id(TICKET_ID).build();
        givenTicket(ticket);

        // execution
        Ticket result = service.clearExternalRef(admin, TICKET_ID);

        // verifications
        assertThat(result).isSameAs(ticket);
        verify(ticketRepository, never()).save(any());
    }

    @Test
    void clearExternalRef_byNonAdmin_forbidden() {
        // setup
        givenTicket(Ticket.builder().id(TICKET_ID).externalRef(REF).build());

        // execution + verifications
        assertThatThrownBy(() -> service.clearExternalRef(agent(), TICKET_ID))
                .isInstanceOf(ForbiddenException.class);
        verify(ticketRepository, never()).save(any());
    }

    @Test
    void getTickets_externalRefFilter_passedToTheQuery() {
        // setup
        Query query = new Query();
        when(ticketRepository.buildTicketQuery(any(), any(), any(), any())).thenReturn(query);
        when(ticketRepository.findTicketsWithCursor(eq(query), any(), anyBoolean(), anyInt(), any(), any()))
                .thenReturn(List.of());

        // execution
        service.getTickets(admin, TicketFilterInput.builder().externalSystem("halo").externalId("48213").build(),
                null, null, null);

        // verifications
        ArgumentCaptor<TicketQueryFilter> filter = ArgumentCaptor.forClass(TicketQueryFilter.class);
        verify(ticketRepository).buildTicketQuery(filter.capture(), any(), any(), any());
        assertThat(filter.getValue().getExternalSystem()).isEqualTo("halo");
        assertThat(filter.getValue().getExternalId()).isEqualTo("48213");
    }

    @Test
    void getTickets_updatedFrom_passedToTheQuery() {
        // setup
        Instant from = Instant.parse("2026-12-10T12:00:00Z");
        Query query = new Query();
        when(ticketRepository.buildTicketQuery(any(), any(), any(), any())).thenReturn(query);
        when(ticketRepository.findTicketsWithCursor(eq(query), any(), anyBoolean(), anyInt(), any(), any()))
                .thenReturn(List.of());

        // execution
        service.getTickets(admin, TicketFilterInput.builder().updatedFrom(from).build(), null, null, null);

        // verifications
        ArgumentCaptor<TicketQueryFilter> filter = ArgumentCaptor.forClass(TicketQueryFilter.class);
        verify(ticketRepository).buildTicketQuery(filter.capture(), any(), any(), any());
        assertThat(filter.getValue().getUpdatedFrom()).isEqualTo(from);
    }

    @Test
    void create_refWithSpacesAndCapitals_storedNormalized() {
        // execution
        service.createTicket(admin, CreateTicketInput.builder().title("Printer")
                .externalRef(new TicketExternalRef(" Halo ", " 48213 ", " https://psa.example/t/48213 ")).build());

        // verifications
        assertThat(savedTicket().getExternalRef()).isEqualTo(REF);
        verify(ticketRepository).findByExternalRefSystemAndExternalRefExternalId("halo", "48213");
    }

    @Test
    void setExternalRef_refWithSpacesAndCapitals_sameAsStoredRef_noop() {
        // setup
        Ticket ticket = Ticket.builder().id(TICKET_ID).externalRef(REF).build();
        givenTicket(ticket);

        // execution
        Ticket result = service.setExternalRef(admin, TICKET_ID,
                new TicketExternalRef("HALO", "48213 ", "https://psa.example/t/48213"));

        // verifications
        assertThat(result).isSameAs(ticket);
        verify(ticketRepository, never()).save(any());
    }

    @Test
    void setExternalRef_refWithSpacesAndCapitals_heldByOther_conflict() {
        // setup
        givenTicket(Ticket.builder().id(TICKET_ID).build());
        givenRefHeldBy(OTHER_ID);

        // execution + verifications
        assertThatThrownBy(() -> service.setExternalRef(admin, TICKET_ID, new TicketExternalRef("Halo", " 48213", null)))
                .isInstanceOfSatisfying(TicketExternalRefConflictException.class,
                        conflict -> assertThat(conflict.getTicketId()).isEqualTo(OTHER_ID));
    }

    @Test
    void getTickets_externalRefFilterWithSpacesAndCapitals_normalized() {
        // setup
        Query query = new Query();
        when(ticketRepository.buildTicketQuery(any(), any(), any(), any())).thenReturn(query);
        when(ticketRepository.findTicketsWithCursor(eq(query), any(), anyBoolean(), anyInt(), any(), any()))
                .thenReturn(List.of());

        // execution
        service.getTickets(admin, TicketFilterInput.builder().externalSystem(" HALO").externalId("48213 ").build(),
                null, null, null);

        // verifications
        ArgumentCaptor<TicketQueryFilter> filter = ArgumentCaptor.forClass(TicketQueryFilter.class);
        verify(ticketRepository).buildTicketQuery(filter.capture(), any(), any(), any());
        assertThat(filter.getValue().getExternalSystem()).isEqualTo("halo");
        assertThat(filter.getValue().getExternalId()).isEqualTo("48213");
    }

    private static AuthPrincipal agent() {
        return AuthPrincipal.builder().id("machine-1").actorType(ActorType.AGENT).build();
    }

    private void givenTicket(Ticket ticket) {
        when(ticketRepository.findById(ticket.getId())).thenReturn(Optional.of(ticket));
    }

    private void givenRefHeldBy(String ticketId) {
        when(ticketRepository.findByExternalRefSystemAndExternalRefExternalId("halo", "48213"))
                .thenReturn(Optional.of(Ticket.builder().id(ticketId).externalRef(REF).build()));
    }

    private Ticket savedTicket() {
        ArgumentCaptor<Ticket> saved = ArgumentCaptor.forClass(Ticket.class);
        verify(ticketRepository).save(saved.capture());
        return saved.getValue();
    }
}
