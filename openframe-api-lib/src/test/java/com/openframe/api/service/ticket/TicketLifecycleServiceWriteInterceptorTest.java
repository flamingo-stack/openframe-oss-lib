package com.openframe.api.service.ticket;

import com.openframe.api.dto.ticket.TransitionTicketInput;
import com.openframe.api.service.ApiAudit;
import com.openframe.api.service.ticket.spi.TicketEventListener;
import com.openframe.api.service.ticket.spi.TicketWriteInterceptor;
import com.openframe.data.document.ticket.Ticket;
import com.openframe.data.document.ticket.TicketStatusDefinition;
import com.openframe.data.document.ticket.TicketStatusKind;
import com.openframe.data.document.ticket.filter.TicketQueryFilter;
import com.openframe.data.repository.ticket.TicketRepository;
import com.openframe.data.repository.ticket.TicketStatusDefinitionRepository;
import com.openframe.data.service.TenantIdProvider;
import com.openframe.security.authentication.ActorType;
import com.openframe.security.authentication.AuthPrincipal;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.Function;
import java.util.function.Supplier;
import org.springframework.dao.OptimisticLockingFailureException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class TicketLifecycleServiceWriteInterceptorTest {

    @Mock private TicketRepository ticketRepository;
    @Mock private TicketStatusDefinitionRepository statusRepository;
    @Mock private TicketTransitionPolicyValidator transitionPolicy;
    @Mock private TenantIdProvider tenantIdProvider;
    @Mock private TicketTagService ticketTagService;
    @Mock private TicketIdsForFilter ticketIdsForFilter;
    @Mock private TicketQueryFilterMapper ticketQueryFilterMapper;
    @Mock private TicketResolverStamp ticketResolverStamp;
    @Mock private TicketStatusHistoryService historyService;
    @Mock private TicketEventListener listener;
    @Mock private ApiAudit apiAudit;

    private final AuthPrincipal admin = AuthPrincipal.builder().id("admin-1").actorType(ActorType.ADMIN).build();
    private final TicketStatusDefinition techRequired = status("st-tech", TicketStatusKind.TECH_REQUIRED);
    private final TicketStatusDefinition resolved = status("st-resolved", TicketStatusKind.RESOLVED);
    private final TicketStatusDefinition archived = status("st-archived", TicketStatusKind.ARCHIVED);
    private final RecordingInterceptor interceptor = new RecordingInterceptor();

    private TicketLifecycleService service;

    @BeforeEach
    void setUp() {
        service = new TicketLifecycleService(ticketRepository, statusRepository, transitionPolicy, tenantIdProvider,
                ticketTagService, ticketIdsForFilter, ticketQueryFilterMapper, ticketResolverStamp, historyService,
                List.of(listener), apiAudit);
        service.setWriteInterceptor(interceptor);
        when(apiAudit.transitionTicket(any(), any())).thenAnswer(call ->
                call.<Function<ApiAudit.TicketTransition, Ticket>>getArgument(1)
                        .apply(mock(ApiAudit.TicketTransition.class)));
        for (TicketStatusDefinition status : List.of(techRequired, resolved, archived)) {
            when(statusRepository.findById(status.getId())).thenReturn(Optional.of(status));
            when(statusRepository.findByKind(status.getKind())).thenReturn(Optional.of(status));
            when(transitionPolicy.validateAndResolve(any(), eq(status.getId()))).thenReturn(status);
        }
        when(ticketRepository.save(any(Ticket.class))).thenAnswer(call -> {
            assertThat(interceptor.running).as("the save runs inside the interceptor").isTrue();
            return call.getArgument(0);
        });
    }

    @Test
    void transition_savedInsideTheInterceptorWithTheCallerAndThePreviousStatus() {
        givenTicket(techRequired);

        Ticket moved = service.transition(admin, transitionTo(resolved));

        assertThat(interceptor.principals).containsExactly(admin);
        assertThat(interceptor.from).containsExactly(techRequired);
        assertThat(interceptor.written).containsExactly(Optional.of(moved));
        assertThat(moved.getStatusId()).isEqualTo("st-resolved");
    }

    @Test
    void transition_sameStatus_nothingIntercepted() {
        givenTicket(resolved);

        service.transition(admin, transitionTo(resolved));

        assertThat(interceptor.principals).isEmpty();
    }

    @Test
    void transition_interceptorFails_noHistoryAndNoListener() {
        givenTicket(techRequired);
        interceptor.failure = new IllegalStateException("event not written");

        assertThatThrownBy(() -> service.transition(admin, transitionTo(resolved))).isSameAs(interceptor.failure);
        verifyNoInteractions(historyService, listener);
    }

    @Test
    void transition_historyIsWrittenOutsideTheInterceptor() {
        givenTicket(techRequired);
        List<Boolean> runningAtHistory = new ArrayList<>();
        org.mockito.Mockito.doAnswer(_ -> runningAtHistory.add(interceptor.running))
                .when(historyService).record(any(), any(), any(), any(), any());

        service.transition(admin, transitionTo(resolved));

        assertThat(runningAtHistory).containsExactly(false);
    }

    @Test
    void archiveResolvedTickets_everyTicketInterceptedOnItsOwn() {
        Ticket first = Ticket.builder().id("t-1").statusId("st-resolved").build();
        Ticket second = Ticket.builder().id("t-2").statusId("st-resolved").build();
        when(ticketQueryFilterMapper.toQueryFilter(any())).thenReturn(new TicketQueryFilter());
        when(ticketRepository.findTicketsWithCursor(any(), any(), anyBoolean(), anyInt(), anyString(), anyString()))
                .thenReturn(List.of(first, second));
        when(ticketRepository.moveFromStatus("t-1", "st-resolved", "st-archived", TicketStatusKind.ARCHIVED))
                .thenReturn(Optional.of(first));
        when(ticketRepository.moveFromStatus("t-2", "st-resolved", "st-archived", TicketStatusKind.ARCHIVED))
                .thenReturn(Optional.empty());

        List<String> archivedIds = service.archiveResolvedTickets(admin, null);

        assertThat(interceptor.principals).containsExactly(admin, admin);
        assertThat(interceptor.from).containsExactly(resolved, resolved);
        assertThat(interceptor.written).containsExactly(Optional.of(first), Optional.empty());
        assertThat(archivedIds).containsExactly("t-1");
        verify(listener).onTicketsArchived(List.of("t-1"), admin);
    }

    @Test
    void archiveResolvedTickets_aTicketStaysBusy_theOthersAreArchivedAuditedAndAnnounced() {
        Ticket first = Ticket.builder().id("t-1").statusId("st-resolved").build();
        Ticket busy = Ticket.builder().id("t-2").statusId("st-resolved").build();
        Ticket third = Ticket.builder().id("t-3").statusId("st-resolved").build();
        when(ticketQueryFilterMapper.toQueryFilter(any())).thenReturn(new TicketQueryFilter());
        when(ticketRepository.findTicketsWithCursor(any(), any(), anyBoolean(), anyInt(), anyString(), anyString()))
                .thenReturn(List.of(first, busy, third));
        when(ticketRepository.moveFromStatus("t-1", "st-resolved", "st-archived", TicketStatusKind.ARCHIVED))
                .thenReturn(Optional.of(first));
        when(ticketRepository.moveFromStatus("t-2", "st-resolved", "st-archived", TicketStatusKind.ARCHIVED))
                .thenThrow(new OptimisticLockingFailureException("write conflict"));
        when(ticketRepository.moveFromStatus("t-3", "st-resolved", "st-archived", TicketStatusKind.ARCHIVED))
                .thenReturn(Optional.of(third));

        List<String> archivedIds = service.archiveResolvedTickets(admin, null);

        assertThat(archivedIds).containsExactly("t-1", "t-3");
        verify(apiAudit).recordTicketsArchived(eq(List.of(first, third)), any());
        verify(listener).onTicketsArchived(List.of("t-1", "t-3"), admin);
    }

    private void givenTicket(TicketStatusDefinition status) {
        Ticket ticket = Ticket.builder().id("t-1").statusId(status.getId()).statusKind(status.getKind()).build();
        when(ticketRepository.findById("t-1")).thenReturn(Optional.of(ticket));
    }

    private static TransitionTicketInput transitionTo(TicketStatusDefinition target) {
        return TransitionTicketInput.builder().ticketId("t-1").toStatusId(target.getId()).build();
    }

    private static TicketStatusDefinition status(String id, TicketStatusKind kind) {
        return TicketStatusDefinition.builder().id(id).kind(kind).name(kind.name()).build();
    }

    private static class RecordingInterceptor implements TicketWriteInterceptor {

        private final List<AuthPrincipal> principals = new ArrayList<>();
        private final List<TicketStatusDefinition> from = new ArrayList<>();
        private final List<Optional<Ticket>> written = new ArrayList<>();
        private boolean running;
        private RuntimeException failure;

        @Override
        public Optional<Ticket> onStatusChange(AuthPrincipal principal, TicketStatusDefinition previous,
                                               Supplier<Optional<Ticket>> write) {
            principals.add(principal);
            from.add(previous);
            running = true;
            Optional<Ticket> result = write.get();
            running = false;
            if (failure != null) {
                throw failure;
            }
            written.add(result);
            return result;
        }
    }
}
