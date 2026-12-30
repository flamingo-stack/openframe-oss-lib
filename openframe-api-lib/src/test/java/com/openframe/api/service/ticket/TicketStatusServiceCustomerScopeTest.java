package com.openframe.api.service.ticket;

import com.openframe.api.dto.ticket.DeleteTicketStatusInput;
import com.openframe.api.exception.ticket.TicketStatusInUseException;
import com.openframe.api.service.ApiAudit;
import com.openframe.api.service.ScopedTestCallers;
import com.openframe.core.access.SystemJob;
import com.openframe.data.document.ticket.Ticket;
import com.openframe.data.document.ticket.TicketStatusDefinition;
import com.openframe.data.repository.ticket.TicketRepository;
import com.openframe.data.repository.ticket.TicketStatusDefinitionRepository;
import com.openframe.security.authentication.ActorType;
import com.openframe.security.authentication.AuthPrincipal;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;

import static com.openframe.data.document.ticket.TicketStatusKind.CUSTOM;
import static com.openframe.data.document.ticket.TicketStatusKind.TECH_REQUIRED;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Deleting a ticket status for a person limited to some customers: the tickets of every customer are counted and
 * moved, since the statuses are tenant-wide, and the refusal tells how many only when the caller sees them all.
 */
class TicketStatusServiceCustomerScopeTest {

    private static final AuthPrincipal ADMIN = AuthPrincipal.builder().id("u-1").actorType(ActorType.ADMIN).build();

    private final TicketStatusDefinitionRepository statusRepository = mock(TicketStatusDefinitionRepository.class);
    private final TicketRepository ticketRepository = mock(TicketRepository.class);
    private final TicketTransitionPolicyValidator transitionPolicy = mock(TicketTransitionPolicyValidator.class);
    private final TicketStatusService service = new TicketStatusService(statusRepository, mock(ApiAudit.class),
            ticketRepository, transitionPolicy);

    private final TicketStatusDefinition onHold = TicketStatusDefinition.builder().id("st-hold").kind(CUSTOM).build();
    private final TicketStatusDefinition techRequired =
            TicketStatusDefinition.builder().id("st-tech").kind(TECH_REQUIRED).build();

    @AfterEach
    void signOut() {
        SecurityContextHolder.clearContext();
    }

    @Test
    @DisplayName("A status used only by another customer's tickets is in use for a person limited to A, with no count")
    void usedOnlyByOtherCustomers_isInUseWithoutACount() {
        ScopedTestCallers.signInScopedTo("org-a");
        when(statusRepository.findById("st-hold")).thenReturn(Optional.of(onHold));
        ticketsOnHold(2, 0);

        assertThatThrownBy(() -> service.delete(ADMIN, delete(null)))
                .isInstanceOfSatisfying(TicketStatusInUseException.class, refusal ->
                        assertThat(refusal.getExtensions()).isEqualTo(java.util.Map.of("statusId", "st-hold")));
        verify(statusRepository, never()).delete(any());
    }

    @Test
    @DisplayName("A status used only by the caller's tickets is in use with their count")
    void usedOnlyByTheirCustomers_isInUseWithTheCount() {
        ScopedTestCallers.signInScopedTo("org-a");
        when(statusRepository.findById("st-hold")).thenReturn(Optional.of(onHold));
        ticketsOnHold(2, 2);

        assertThatThrownBy(() -> service.delete(ADMIN, delete(null)))
                .isInstanceOfSatisfying(TicketStatusInUseException.class, refusal ->
                        assertThat(refusal.getExtensions()).containsEntry("affectedTicketCount", 2L));
    }

    @Test
    @DisplayName("With a replacement, every customer's tickets are read and moved as the system")
    void withAReplacement_movesEveryCustomersTicketsAsTheSystem() {
        ScopedTestCallers.signInScopedTo("org-a");
        when(statusRepository.findById("st-hold")).thenReturn(Optional.of(onHold));
        when(statusRepository.findById("st-tech")).thenReturn(Optional.of(techRequired));
        when(transitionPolicy.allowedKinds(CUSTOM)).thenReturn(Set.of(TECH_REQUIRED));
        ticketsOnHold(3, 1);
        AtomicBoolean movedAsSystem = new AtomicBoolean();
        when(ticketRepository.findAuditFieldsByStatusId("st-hold")).thenAnswer(call -> List.of(Ticket.builder().build()));
        when(ticketRepository.reassignTicketsToStatus("st-hold", "st-tech", TECH_REQUIRED)).thenAnswer(call -> {
            movedAsSystem.set(SystemJob.isRunning());
            return 3;
        });

        assertThat(service.delete(ADMIN, delete("st-tech"))).isEqualTo(3L);

        assertThat(movedAsSystem).isTrue();
        verify(statusRepository).delete(onHold);
    }

    @Test
    @DisplayName("A person with every customer is told the total, as before")
    void everyCustomer_isToldTheTotal() {
        when(statusRepository.findById("st-hold")).thenReturn(Optional.of(onHold));
        ticketsOnHold(5, 5);

        assertThatThrownBy(() -> service.delete(ADMIN, delete(null)))
                .isInstanceOfSatisfying(TicketStatusInUseException.class, refusal ->
                        assertThat(refusal.getExtensions()).containsEntry("affectedTicketCount", 5L));
    }

    /** {@code total} tickets on the status for the system, {@code visible} of them for the caller. */
    private void ticketsOnHold(long total, long visible) {
        when(ticketRepository.countByStatusId("st-hold")).thenAnswer(call -> SystemJob.isRunning() ? total : visible);
    }

    private static DeleteTicketStatusInput delete(String replacementId) {
        return DeleteTicketStatusInput.builder().id("st-hold").replacementStatusId(replacementId).build();
    }
}
