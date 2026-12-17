package com.openframe.api.service.ticket;

import com.openframe.api.dto.ticket.TicketFilterInput;
import com.openframe.api.service.AssignmentService;
import com.openframe.api.service.device.ClientOwnerScopeResolver;
import com.openframe.api.service.ticket.spi.TicketEventListener;
import com.openframe.data.document.ticket.Ticket;
import com.openframe.data.document.ticket.TicketCreationSource;
import com.openframe.data.document.ticket.TicketStatusKind;
import com.openframe.data.document.ticket.TicketType;
import com.openframe.data.document.ticket.filter.TicketQueryFilter;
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
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Spy;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.mongodb.core.query.Query;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Status filtering is expressed in lifecycle status ids and nothing else: what the caller asks for
 * has to reach the repository query unchanged, and an absent filter must not silently narrow the
 * result set.
 */
@ExtendWith(MockitoExtension.class)
class TicketServiceStatusFilterTest {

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
    @Mock private ClientOwnerScopeResolver clientOwnerScopeResolver;
    @Mock private TicketEventListener listener;

    @Spy private List<TicketEventListener> listeners = new ArrayList<>();
    @Spy private TicketQueryFilterMapper ticketQueryFilterMapper =
            new TicketQueryFilterMapper(mock(TicketStalenessResolver.class), mock(TicketRequesterReader.class));

    @InjectMocks private TicketService service;

    private final AuthPrincipal admin = AuthPrincipal.builder()
            .id("admin-1")
            .actorType(ActorType.ADMIN)
            .build();

    @Test
    void getTickets_forwardsStatusIdsToTheQuery() {
        List<String> statusIds = List.of("st-ai", "st-tech");
        givenRepositoryReturns(List.of(ticket("ticket-1")));

        service.getTickets(admin, TicketFilterInput.builder().statusIds(statusIds).build(), null, null, null);

        assertThat(capturedFilter().getStatusIds()).isEqualTo(statusIds);
    }

    @Test
    void getTickets_forwardsEscalatedByUserToTheQuery() {
        givenRepositoryReturns(List.of(ticket("ticket-1")));

        service.getTickets(admin, TicketFilterInput.builder().escalatedByUser(true).build(), null, null, null);

        assertThat(capturedFilter().getEscalatedByUser()).isTrue();
    }

    @Test
    void getTickets_withoutFilter_appliesNoStatusNarrowing() {
        givenRepositoryReturns(List.of(ticket("ticket-1")));

        service.getTickets(admin, null, null, null, null);

        assertThat(capturedFilter().getStatusIds()).isNull();
    }

    @Test
    void getTickets_forwardsCreationSourcesToTheQuery() {
        List<TicketCreationSource> creationSources =
                List.of(TicketCreationSource.EMAIL, TicketCreationSource.FAE_FORM);
        givenRepositoryReturns(List.of(ticket("ticket-1")));

        service.getTickets(admin, TicketFilterInput.builder().creationSources(creationSources).build(),
                null, null, null);

        assertThat(capturedFilter().getCreationSources())
                .containsExactly(TicketCreationSource.EMAIL, TicketCreationSource.FAE_FORM);
    }

    // guard: green before implementation
    @ParameterizedTest
    @NullAndEmptySource
    void getTickets_creationSourcesNullOrEmpty_noSourceNarrowing(List<TicketCreationSource> creationSources) {
        givenRepositoryReturns(List.of(ticket("ticket-1")));

        service.getTickets(admin, TicketFilterInput.builder().creationSources(creationSources).build(),
                null, null, null);

        assertThat(capturedFilter().getCreationSources()).isNullOrEmpty();
    }

    // guard: green before implementation
    @Test
    void getTickets_withoutFilter_noSourceNarrowing() {
        givenRepositoryReturns(List.of(ticket("ticket-1")));

        service.getTickets(admin, null, null, null, null);

        assertThat(capturedFilter().getCreationSources()).isNullOrEmpty();
    }

    @Test
    void getTickets_forAgent_isScopedToTheOwningMachine() {
        AuthPrincipal agent = AuthPrincipal.builder()
                .id("agent-1")
                .actorType(ActorType.AGENT)
                .machineId("machine-7")
                .build();
        ClientOwnerScope scope = new ClientOwnerScope("machine-7", "org-7", null);
        when(clientOwnerScopeResolver.isOwnerScoped(agent)).thenReturn(true);
        when(clientOwnerScopeResolver.scopeOf(agent)).thenReturn(scope);
        givenRepositoryReturns(List.of());

        service.getTickets(agent, TicketFilterInput.builder().build(), null, null, null);

        verify(ticketRepository).buildTicketQuery(any(), isNull(), any(), eq(scope));
    }

    @Test
    void getTickets_types_passedToTheQuery() {
        // setup
        List<TicketType> types = List.of(TicketType.INCIDENT);
        givenRepositoryReturns(List.of(ticket("ticket-1")));

        // execution
        service.getTickets(admin, TicketFilterInput.builder().types(types).build(), null, null, null);

        // verifications
        assertThat(capturedFilter().getTypes()).containsExactly(TicketType.INCIDENT);
    }

    @Test
    void getTicketsByPosition_types_passedToTheQuery() {
        // setup
        List<TicketType> types = List.of(TicketType.INCIDENT, TicketType.SUPPORT_REQUEST);
        givenRepositoryReturns(List.of());

        // execution
        service.getTicketsByPosition(admin, TicketFilterInput.builder().types(types).build(), null, null, null);

        // verifications
        assertThat(capturedFilter().getTypes())
                .containsExactly(TicketType.INCIDENT, TicketType.SUPPORT_REQUEST);
    }

    private void givenRepositoryReturns(List<Ticket> page) {
        Query query = new Query();
        when(ticketRepository.buildTicketQuery(any(), any(), any(), any())).thenReturn(query);
        when(ticketRepository.countTickets(query)).thenReturn((long) page.size());
        when(ticketRepository.findTicketsWithCursor(eq(query), any(), anyBoolean(), anyInt(), any(), any()))
                .thenReturn(page);
    }

    private TicketQueryFilter capturedFilter() {
        ArgumentCaptor<TicketQueryFilter> captor = ArgumentCaptor.forClass(TicketQueryFilter.class);
        verify(ticketRepository).buildTicketQuery(captor.capture(), any(), any(), any());
        return captor.getValue();
    }

    private static Ticket ticket(String id) {
        return Ticket.builder()
                .id(id)
                .statusId("st-ai")
                .statusKind(TicketStatusKind.AI_ASSISTANCE)
                .build();
    }
}
