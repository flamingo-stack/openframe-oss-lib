package com.openframe.api.service.ticket;

import com.openframe.api.dto.ticket.DeleteTicketStatusInput;
import com.openframe.api.service.ApiAudit;
import com.openframe.api.service.ticket.spi.TicketWriteInterceptor;
import com.openframe.data.document.ticket.Ticket;
import com.openframe.data.document.ticket.TicketStatusDefinition;
import com.openframe.data.document.ticket.TicketStatusKind;
import com.openframe.data.repository.ticket.TicketRepository;
import com.openframe.data.repository.ticket.TicketStatusDefinitionRepository;
import com.openframe.security.authentication.ActorType;
import com.openframe.security.authentication.AuthPrincipal;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InOrder;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.function.Supplier;
import org.springframework.dao.OptimisticLockingFailureException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Deleting a custom status moves its tickets, and that is a status change of each of them. */
@ExtendWith(MockitoExtension.class)
class TicketStatusServiceWriteInterceptorTest {

    private static final AuthPrincipal ADMIN = AuthPrincipal.builder().id("admin-1").actorType(ActorType.ADMIN).build();

    @Mock private TicketStatusDefinitionRepository statusRepository;
    @Mock private ApiAudit apiAudit;
    @Mock private TicketRepository ticketRepository;
    @Mock private TicketTransitionPolicyValidator transitionPolicy;
    @InjectMocks private TicketStatusService service;

    private final TicketStatusDefinition onHold =
            TicketStatusDefinition.builder().id("st-hold").kind(TicketStatusKind.CUSTOM).name("On Hold").build();
    private final TicketStatusDefinition techRequired =
            TicketStatusDefinition.builder().id("st-tech").kind(TicketStatusKind.TECH_REQUIRED).name("Tech").build();
    private final List<String> intercepted = new ArrayList<>();

    @BeforeEach
    void setUp() {
        when(statusRepository.findById("st-hold")).thenReturn(Optional.of(onHold));
        when(statusRepository.findById("st-tech")).thenReturn(Optional.of(techRequired));
        when(transitionPolicy.allowedKinds(TicketStatusKind.CUSTOM)).thenReturn(Set.of(TicketStatusKind.TECH_REQUIRED));
        when(ticketRepository.countByStatusId("st-hold")).thenReturn(2L);
        when(ticketRepository.findAuditFieldsByStatusId("st-hold"))
                .thenReturn(List.of(Ticket.builder().id("t-1").build(), Ticket.builder().id("t-2").build()));
    }

    @Test
    void delete_eachChangeNeeded_everyTicketMovedThroughTheInterceptorBeforeTheStatusIsGone() {
        when(ticketRepository.moveFromStatus(any(), any(), any(), any()))
                .thenAnswer(call -> Optional.of(Ticket.builder().id(call.getArgument(0)).build()));
        service.setWriteInterceptor(interceptor(true));

        service.delete(ADMIN, DeleteTicketStatusInput.builder().id("st-hold").replacementStatusId("st-tech").build());

        assertThat(intercepted).containsExactly("admin-1:st-hold:t-1", "admin-1:st-hold:t-2");
        InOrder order = inOrder(ticketRepository, statusRepository);
        order.verify(ticketRepository).moveFromStatus("t-1", "st-hold", "st-tech", TicketStatusKind.TECH_REQUIRED);
        order.verify(ticketRepository).moveFromStatus("t-2", "st-hold", "st-tech", TicketStatusKind.TECH_REQUIRED);
        order.verify(ticketRepository).reassignTicketsToStatus("st-hold", "st-tech", TicketStatusKind.TECH_REQUIRED);
        order.verify(statusRepository).delete(onHold);
    }

    @Test
    void delete_aTicketStaysBusy_theCommonUpdateTakesItAndTheStatusIsStillDeleted() {
        when(ticketRepository.moveFromStatus("t-1", "st-hold", "st-tech", TicketStatusKind.TECH_REQUIRED))
                .thenThrow(new OptimisticLockingFailureException("write conflict"));
        when(ticketRepository.moveFromStatus("t-2", "st-hold", "st-tech", TicketStatusKind.TECH_REQUIRED))
                .thenReturn(Optional.of(Ticket.builder().id("t-2").build()));
        service.setWriteInterceptor(interceptor(true));

        service.delete(ADMIN, DeleteTicketStatusInput.builder().id("st-hold").replacementStatusId("st-tech").build());

        assertThat(intercepted).containsExactly("admin-1:st-hold:t-2");
        InOrder order = inOrder(ticketRepository, statusRepository, apiAudit);
        order.verify(ticketRepository).reassignTicketsToStatus("st-hold", "st-tech", TicketStatusKind.TECH_REQUIRED);
        order.verify(statusRepository).delete(onHold);
        order.verify(apiAudit).recordTicketsMovedToStatus(any(), any());
    }

    @Test
    void delete_nobodyNeedsEachChange_oneUpdateForAll() {
        service.setWriteInterceptor(interceptor(false));

        service.delete(ADMIN, DeleteTicketStatusInput.builder().id("st-hold").replacementStatusId("st-tech").build());

        assertThat(intercepted).isEmpty();
        verify(ticketRepository, never()).moveFromStatus(any(), any(), any(), any());
        verify(ticketRepository).reassignTicketsToStatus("st-hold", "st-tech", TicketStatusKind.TECH_REQUIRED);
    }

    @Test
    void delete_noInterceptor_oneUpdateForAll() {
        service.delete(ADMIN, DeleteTicketStatusInput.builder().id("st-hold").replacementStatusId("st-tech").build());

        verify(ticketRepository, never()).moveFromStatus(any(), any(), any(), any());
        verify(ticketRepository).reassignTicketsToStatus("st-hold", "st-tech", TicketStatusKind.TECH_REQUIRED);
    }

    private TicketWriteInterceptor interceptor(boolean needsEach) {
        return new TicketWriteInterceptor() {
            @Override
            public boolean needsEachStatusChange() {
                return needsEach;
            }

            @Override
            public Optional<Ticket> onStatusChange(AuthPrincipal principal, TicketStatusDefinition from,
                                                   Supplier<Optional<Ticket>> write) {
                Optional<Ticket> moved = write.get();
                intercepted.add(principal.getId() + ":" + from.getId() + ":" + moved.orElseThrow().getId());
                return moved;
            }
        };
    }
}
