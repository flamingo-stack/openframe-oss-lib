package com.openframe.api.service.ticket;

import com.openframe.api.exception.ticket.InvalidTicketTransitionException;
import com.openframe.api.exception.ticket.TicketStatusLockedByApprovalException;
import com.openframe.api.exception.ticket.TicketStatusNotFoundException;
import com.openframe.api.service.ticket.spi.TicketClientConversationGate;
import com.openframe.data.document.ticket.Ticket;
import com.openframe.data.document.ticket.TicketCreationSource;
import com.openframe.data.document.ticket.TicketResolver;
import com.openframe.data.document.ticket.TicketStatusDefinition;
import com.openframe.data.document.ticket.TicketStatusHistory;
import com.openframe.data.document.ticket.TicketStatusKind;
import com.openframe.data.repository.ticket.TicketStatusDefinitionRepository;
import com.openframe.data.repository.ticket.TicketStatusHistoryRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.beans.factory.ObjectProvider;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * Reopen-to-assistant is the guarded edge: it needs a client conversation to come back to and a
 * history that never visited a human stage — once people owned a ticket, reopening returns it to
 * people. Everything else follows the kind matrix.
 */
@ExtendWith(MockitoExtension.class)
class TicketTransitionPolicyValidatorTest {

    private static final String TICKET_ID = "ticket-1";
    private static final String APPROVAL_ID = "approval-1";

    @Mock private TicketStatusDefinitionRepository statusRepository;
    @Mock private TicketStatusHistoryRepository historyRepository;
    @Mock private TicketClientConversationGate conversationGate;
    @Mock private ObjectProvider<TicketClientConversationGate> gateProvider;

    private TicketTransitionPolicyValidator validator;

    private final TicketStatusDefinition resolved = definition("st-resolved", TicketStatusKind.RESOLVED, "Resolved");
    private final TicketStatusDefinition archived = definition("st-archived", TicketStatusKind.ARCHIVED, "Archived");
    private final TicketStatusDefinition techRequired = definition("st-tech", TicketStatusKind.TECH_REQUIRED, "Tech Required");
    private final TicketStatusDefinition inProgress = definition("st-custom", TicketStatusKind.CUSTOM, "In Progress");
    private final TicketStatusDefinition aiAssistance = definition("st-ai", TicketStatusKind.AI_ASSISTANCE, "AI Handling");

    @BeforeEach
    void setUp() {
        validator = new TicketTransitionPolicyValidator(statusRepository, historyRepository, gateProvider);
        lenient().when(gateProvider.getIfAvailable()).thenReturn(conversationGate);
    }

    @Test
    void allowedNext_resolvedTicket_excludesAiAssistance() {
        // setup
        // AI Handling is filtered out before the reopen gate is ever consulted
        when(statusRepository.findAllByOrderByPositionAsc())
                .thenReturn(List.of(aiAssistance, inProgress, techRequired, resolved, archived));

        // execution
        List<TicketStatusDefinition> next = validator.allowedNext(closedTicket(resolved));

        // verifications — AI Handling stays off the menu
        assertThat(next).containsExactly(inProgress, techRequired, archived);
    }

    @Test
    void allowedNextFor_resolvedStatus_excludesAiAssistance() {
        // setup
        List<TicketStatusDefinition> statuses =
                List.of(aiAssistance, inProgress, techRequired, resolved, archived);

        // execution
        List<TicketStatusDefinition> next = validator.allowedNextFor(resolved, statuses);

        // verifications
        assertThat(next).containsExactly(inProgress, techRequired, archived);
    }

    @Test
    void resolveTarget_unknownStatus_isNotFound() {
        // setup
        when(statusRepository.findById("st-gone")).thenReturn(Optional.empty());

        // execution + verifications
        assertThatThrownBy(() -> validator.resolveTarget("st-gone")).isInstanceOf(TicketStatusNotFoundException.class);
    }

    @Test
    void validate_resolvedToCustom_allowed() {
        // execution + verifications
        assertThatCode(() -> validator.validate(closedTicket(resolved), inProgress))
                .doesNotThrowAnyException();
    }

    @Test
    void validate_faeTicketThatNeverLeftAi_allowed() {
        // setup — resolved straight from the assistant, never touched a human stage
        when(conversationGate.hasClientConversation(TICKET_ID)).thenReturn(true);
        when(historyRepository.findByTicketIdOrderByCreatedAtAsc(TICKET_ID))
                .thenReturn(List.of(transition("AI_ASSISTANCE", "RESOLVED")));

        // execution + verifications
        assertThatCode(() -> validator.validate(closedTicket(resolved), aiAssistance))
                .doesNotThrowAnyException();
    }

    @Test
    void validate_ticketThatVisitedTechnicians_rejected() {
        // setup — the history shows an escalation; once people owned it, it returns to people
        when(conversationGate.hasClientConversation(TICKET_ID)).thenReturn(true);
        when(historyRepository.findByTicketIdOrderByCreatedAtAsc(TICKET_ID))
                .thenReturn(List.of(transition("AI_ASSISTANCE", "TECH_REQUIRED"),
                        transition("TECH_REQUIRED", "RESOLVED")));
        when(statusRepository.findAllByOrderByPositionAsc())
                .thenReturn(List.of(aiAssistance, techRequired, resolved, archived));

        // execution + verifications
        assertThatThrownBy(() -> validator.validate(closedTicket(resolved), aiAssistance))
                .isInstanceOf(InvalidTicketTransitionException.class);
    }

    @Test
    void validate_preHistoryTicket_fallsBackToResolver() {
        // setup — closed before the history existed: only an assistant closure is trusted
        when(conversationGate.hasClientConversation(TICKET_ID)).thenReturn(true);
        when(historyRepository.findByTicketIdOrderByCreatedAtAsc(TICKET_ID)).thenReturn(List.of());
        Ticket ticket = closedTicket(resolved);
        ticket.setResolvedBy(TicketResolver.END_USER);

        // execution + verifications
        assertThatCode(() -> validator.validate(ticket, aiAssistance))
                .doesNotThrowAnyException();
    }

    @Test
    void validate_noConversationGateDeployed_reopenToAiRejected() {
        // setup — a deployment without the conversational layer never reopens into the assistant
        when(gateProvider.getIfAvailable()).thenReturn(null);
        when(statusRepository.findAllByOrderByPositionAsc())
                .thenReturn(List.of(aiAssistance, techRequired, resolved, archived));

        // execution + verifications
        assertThatThrownBy(() -> validator.validate(closedTicket(resolved), aiAssistance))
                .isInstanceOf(InvalidTicketTransitionException.class);
    }

    @Test
    void validate_techRequiredWithPendingApproval_rejectedNamingTheRequest() {
        // setup
        when(conversationGate.findPendingApprovalRequestId(TICKET_ID)).thenReturn(Optional.of(APPROVAL_ID));
        Ticket ticket = closedTicket(techRequired);

        // execution
        TicketStatusLockedByApprovalException ex = assertThrows(TicketStatusLockedByApprovalException.class,
                () -> validator.validate(ticket, inProgress));

        // verifications
        assertThat(ex.getMessage()).isEqualTo("Ticket status is locked while approval request approval-1 "
                + "is pending. Approve or reject it before changing the status.");
        assertThat(ex.getExtensions())
                .containsEntry("ticketId", TICKET_ID)
                .containsEntry("approvalRequestId", APPROVAL_ID);
    }

    @Test
    void validate_techRequiredWithoutPendingApproval_allowed() {
        // setup
        when(conversationGate.findPendingApprovalRequestId(TICKET_ID)).thenReturn(Optional.empty());
        Ticket ticket = closedTicket(techRequired);

        // execution + verifications
        assertThatCode(() -> validator.validate(ticket, resolved))
                .doesNotThrowAnyException();
    }

    @Test
    void validate_customStatusTicket_pendingApprovalNotConsulted() {
        // setup
        Ticket ticket = closedTicket(inProgress);

        // execution
        validator.validate(ticket, resolved);

        // verifications
        verify(conversationGate, never()).findPendingApprovalRequestId(TICKET_ID);
    }

    @Test
    void validate_noGateDeployed_techRequiredMovesFreely() {
        // setup
        when(gateProvider.getIfAvailable()).thenReturn(null);
        Ticket ticket = closedTicket(techRequired);

        // execution + verifications
        assertThatCode(() -> validator.validate(ticket, resolved))
                .doesNotThrowAnyException();
    }

    @Test
    void allowedNext_techRequiredWithPendingApproval_nothingOffered() {
        // setup
        when(conversationGate.findPendingApprovalRequestId(TICKET_ID)).thenReturn(Optional.of(APPROVAL_ID));

        // execution
        List<TicketStatusDefinition> next = validator.allowedNext(closedTicket(techRequired));

        // verifications
        assertThat(next).isEmpty();
        verifyNoInteractions(statusRepository);
    }

    // guard: green before implementation
    @ParameterizedTest
    @EnumSource(value = TicketStatusKind.class, names = {"TECH_REQUIRED", "CUSTOM", "RESOLVED", "ARCHIVED"})
    void allowedNext_emailTicket_neverOffersAiAssistance(TicketStatusKind kind) {
        // setup
        when(statusRepository.findAllByOrderByPositionAsc())
                .thenReturn(List.of(aiAssistance, inProgress, techRequired, resolved, archived));
        TicketStatusDefinition current = switch (kind) {
            case TECH_REQUIRED -> techRequired;
            case CUSTOM -> inProgress;
            case RESOLVED -> resolved;
            default -> archived;
        };
        List<TicketStatusDefinition> expected = switch (kind) {
            case TECH_REQUIRED -> List.of(inProgress, resolved);
            case CUSTOM -> List.of(techRequired, resolved);
            case RESOLVED -> List.of(inProgress, techRequired, archived);
            default -> List.of(inProgress, techRequired, resolved);
        };

        // execution
        List<TicketStatusDefinition> next = validator.allowedNext(emailTicket(current));

        // verifications
        assertThat(next).containsExactlyElementsOf(expected);
        assertThat(next).extracting(TicketStatusDefinition::getKind).doesNotContain(TicketStatusKind.AI_ASSISTANCE);
        verifyNoInteractions(historyRepository);
    }

    private Ticket emailTicket(TicketStatusDefinition status) {
        return Ticket.builder()
                .id(TICKET_ID)
                .statusId(status.getId())
                .statusKind(status.getKind())
                .creationSource(TicketCreationSource.EMAIL)
                .build();
    }

    private Ticket closedTicket(TicketStatusDefinition status) {
        return Ticket.builder()
                .id(TICKET_ID)
                .statusId(status.getId())
                .statusKind(status.getKind())
                .build();
    }

    private TicketStatusHistory transition(String fromKind, String toKind) {
        return TicketStatusHistory.builder()
                .ticketId(TICKET_ID).fromStatusKind(fromKind).toStatusKind(toKind).build();
    }

    private static TicketStatusDefinition definition(String id, TicketStatusKind kind, String name) {
        return TicketStatusDefinition.builder().id(id).kind(kind).name(name).build();
    }
}
