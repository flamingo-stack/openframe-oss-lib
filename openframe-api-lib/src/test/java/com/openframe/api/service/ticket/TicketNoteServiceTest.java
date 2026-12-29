package com.openframe.api.service.ticket;

import com.openframe.api.exception.ticket.TicketNotFoundException;
import com.openframe.api.service.ApiAudit;
import com.openframe.audit.AuditAspect;
import com.openframe.audit.AuditCall;
import com.openframe.audit.AuditExpressions;
import com.openframe.audit.AuditedMethodRunner;
import com.openframe.core.exception.ForbiddenException;
import com.openframe.core.exception.NotFoundException;
import com.openframe.data.document.ticket.TicketNote;
import com.openframe.data.repository.ticket.TicketNoteRepository;
import com.openframe.data.repository.ticket.TicketRepository;
import com.openframe.graphql.relay.RelayIdCodec;
import com.openframe.security.access.Access;
import com.openframe.security.access.AccessAuthentication;
import com.openframe.security.access.BuiltInRole;
import com.openframe.security.access.CustomerScope;
import com.openframe.security.access.PrincipalType;
import com.openframe.security.authentication.ActorType;
import com.openframe.security.authentication.AuthPrincipal;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.InOrder;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.aop.aspectj.annotation.AspectJProxyFactory;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.function.Supplier;

import static com.openframe.data.document.audit.AuditAction.TICKET_NOTE_ADD;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class TicketNoteServiceTest {

    private static final String NOTE_ID = "note-1";
    private static final String TICKET_ID = "ticket-1";
    private static final String AUTHOR_ID = "user-1";
    private static final String OLD_TEXT = "Call the customer back";
    private static final String NEW_TEXT = "Customer called, waiting for logs";

    @Mock private TicketNoteRepository noteRepository;
    @Mock private TicketRepository ticketRepository;
    @Mock private TicketActivityService ticketActivityService;
    @Mock private ApiAudit apiAudit;
    @Mock private AuditedMethodRunner auditedMethodRunner;
    @Captor private ArgumentCaptor<AuditCall> callCaptor;
    @InjectMocks private TicketNoteService service;

    @Test
    void updateNote_callerNotAdmin_isRefusedInsideTheAuditedRun() {
        TicketNote note = existingNote();
        runsTheAuditedWork();

        assertThatThrownBy(() -> service.updateNote(agent(), NOTE_ID, NEW_TEXT))
                .isInstanceOf(ForbiddenException.class)
                .hasMessage("Operation requires ADMIN access");
        verify(apiAudit).updateTicketNote(eq(note), eq(false), any());
        verify(noteRepository, never()).save(note);
    }

    @Test
    void updateNote_callerNotTheAuthor_isRefusedInsideTheAuditedRun() {
        TicketNote note = existingNote();
        runsTheAuditedWork();

        assertThatThrownBy(() -> service.updateNote(admin("user-2"), NOTE_ID, NEW_TEXT))
                .isInstanceOf(ForbiddenException.class)
                .hasMessage("Only the author can update this note");
        verify(apiAudit).updateTicketNote(eq(note), eq(false), any());
        verify(noteRepository, never()).save(note);
    }

    @Test
    void deleteNote_callerNotAdmin_isRefusedInsideTheAuditedRun() {
        TicketNote note = existingNote();
        runsTheAuditedDelete();

        assertThatThrownBy(() -> service.deleteNote(agent(), NOTE_ID))
                .isInstanceOf(ForbiddenException.class)
                .hasMessage("Operation requires ADMIN access");
        verify(apiAudit).deleteTicketNote(eq(note), any());
        verify(noteRepository, never()).delete(note);
    }

    @Test
    void deleteNote_callerNotTheAuthor_isRefusedInsideTheAuditedRun() {
        TicketNote note = existingNote();
        runsTheAuditedDelete();

        assertThatThrownBy(() -> service.deleteNote(admin("user-2"), NOTE_ID))
                .isInstanceOf(ForbiddenException.class)
                .hasMessage("Only the author can delete this note");
        verify(apiAudit).deleteTicketNote(eq(note), any());
        verify(noteRepository, never()).delete(note);
    }

    @Test
    void addNote_existingTicket_stampsTicketActivity() {
        when(ticketRepository.existsById(TICKET_ID)).thenReturn(true);
        when(noteRepository.save(any(TicketNote.class))).thenAnswer(invocation -> invocation.getArgument(0));

        TicketNote saved = service.addNote(admin(AUTHOR_ID), TICKET_ID, NEW_TEXT);

        assertThat(saved).extracting(TicketNote::getTicketId, TicketNote::getContent, TicketNote::getAuthorId)
                .containsExactly(TICKET_ID, NEW_TEXT, AUTHOR_ID);
        InOrder order = inOrder(noteRepository, ticketActivityService);
        order.verify(noteRepository).save(any(TicketNote.class));
        order.verify(ticketActivityService).recordActivity(TICKET_ID);
    }

    @Test
    void updateNote_newContent_stampsTicketActivity() {
        TicketNote note = existingNote();
        runsTheAuditedWork();
        when(noteRepository.save(note)).thenReturn(note);

        service.updateNote(admin(AUTHOR_ID), NOTE_ID, NEW_TEXT);

        InOrder order = inOrder(noteRepository, ticketActivityService);
        order.verify(noteRepository).save(note);
        order.verify(ticketActivityService).recordActivity(TICKET_ID);
    }

    @Test
    void deleteNote_byAuthor_stampsTicketActivity() {
        TicketNote note = existingNote();
        runsTheAuditedDelete();

        service.deleteNote(admin(AUTHOR_ID), NOTE_ID);

        InOrder order = inOrder(noteRepository, ticketActivityService);
        order.verify(noteRepository).delete(note);
        order.verify(ticketActivityService).recordActivity(TICKET_ID);
    }

    @Test
    void updateNote_sameContent_doesNotStamp() {
        existingNote();
        runsTheAuditedWork();

        service.updateNote(admin(AUTHOR_ID), NOTE_ID, OLD_TEXT);

        verify(ticketActivityService, never()).recordActivity(anyString());
    }

    @Test
    void updateNote_sameContent_auditedAsUnchanged() {
        // setup
        TicketNote note = existingNote();
        runsTheAuditedWork();

        // execution
        service.updateNote(admin(AUTHOR_ID), NOTE_ID, OLD_TEXT);

        // verifications
        verify(apiAudit).updateTicketNote(eq(note), eq(true), any());
    }

    @Test
    void addNote_ticketMissing_doesNotStamp() {
        when(ticketRepository.existsById(TICKET_ID)).thenReturn(false);

        assertThatThrownBy(() -> service.addNote(admin(AUTHOR_ID), TICKET_ID, NEW_TEXT))
                .isInstanceOf(TicketNotFoundException.class);
        verify(noteRepository, never()).save(any(TicketNote.class));
        verify(ticketActivityService, never()).recordActivity(anyString());
    }

    @Test
    void addNote_callerNotAdmin_doesNotStamp() {
        assertThatThrownBy(() -> service.addNote(agent(), TICKET_ID, NEW_TEXT))
                .isInstanceOf(ForbiddenException.class);
        verify(noteRepository, never()).save(any(TicketNote.class));
        verify(ticketActivityService, never()).recordActivity(anyString());
    }

    @Test
    void updateNote_callerNotTheAuthor_doesNotStamp() {
        existingNote();
        runsTheAuditedWork();

        assertThatThrownBy(() -> service.updateNote(admin("user-2"), NOTE_ID, NEW_TEXT))
                .isInstanceOf(ForbiddenException.class);
        verify(ticketActivityService, never()).recordActivity(anyString());
    }

    @Test
    void deleteNote_callerNotTheAuthor_doesNotStamp() {
        existingNote();
        runsTheAuditedDelete();

        assertThatThrownBy(() -> service.deleteNote(admin("user-2"), NOTE_ID))
                .isInstanceOf(ForbiddenException.class);
        verify(ticketActivityService, never()).recordActivity(anyString());
    }

    @Test
    void updateNote_noteMissing_doesNotStamp() {
        when(noteRepository.findById(NOTE_ID)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.updateNote(admin(AUTHOR_ID), NOTE_ID, NEW_TEXT))
                .isInstanceOf(NotFoundException.class);
        verify(ticketActivityService, never()).recordActivity(anyString());
    }

    @Test
    void deleteNote_noteMissing_doesNotStamp() {
        when(noteRepository.findById(NOTE_ID)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.deleteNote(admin(AUTHOR_ID), NOTE_ID))
                .isInstanceOf(NotFoundException.class);
        verify(ticketActivityService, never()).recordActivity(anyString());
    }

    @Test
    void addNote_stampReturnsNothing_noteStillReturned() {
        when(ticketRepository.existsById(TICKET_ID)).thenReturn(true);
        TicketNote stored = note(NEW_TEXT);
        when(noteRepository.save(any(TicketNote.class))).thenReturn(stored);
        when(ticketActivityService.recordActivity(TICKET_ID)).thenReturn(Optional.empty());

        TicketNote saved = service.addNote(admin(AUTHOR_ID), TICKET_ID, NEW_TEXT);

        assertThat(saved).isSameAs(stored);
    }

    @Test
    void saveSystemNote_doesNotStamp() {
        TicketNote note = TicketNote.builder().id(NOTE_ID).ticketId(TICKET_ID).content(OLD_TEXT).build();
        when(noteRepository.save(note)).thenReturn(note);

        service.saveSystemNote(note);

        verify(ticketActivityService, never()).recordActivity(anyString());
    }

    @Test
    void saveSystemNote_noteOfATicket_auditedAsANoteAddedToThatTicket() {
        // setup
        TicketNote note = note(NEW_TEXT);

        // execution
        audited().saveSystemNote(note);

        // verifications
        verify(auditedMethodRunner).run(callCaptor.capture(), any());
        AuditCall call = callCaptor.getValue();
        assertThat(call.action()).isEqualTo(TICKET_NOTE_ADD);
        assertThat(call.targetIdOf().apply(note)).isEqualTo(TICKET_ID);
        assertThat(call.detailsOf().apply(note)).containsEntry("noteIds", List.of(NOTE_ID));
    }

    @Test
    void updateNote_newContent_returnsNoteWithNewContent() {
        TicketNote note = existingNote();
        runsTheAuditedWork();
        when(noteRepository.save(note)).thenAnswer(invocation -> invocation.getArgument(0));

        TicketNote updated = service.updateNote(admin(AUTHOR_ID), NOTE_ID, NEW_TEXT);

        assertThat(updated).isSameAs(note);
        assertThat(updated.getContent()).isEqualTo(NEW_TEXT);
    }

    @Test
    void updateNote_personLimitedToA_noteOnATicketTheyCannotSee_isNotFoundAndNothingRuns() {
        signInScopedTo("org-a");
        existingNote();
        when(ticketRepository.existsById(TICKET_ID)).thenReturn(false);

        assertThatThrownBy(() -> service.updateNote(admin(AUTHOR_ID), NOTE_ID, NEW_TEXT))
                .isInstanceOf(NotFoundException.class);
        assertThatThrownBy(() -> service.deleteNote(admin(AUTHOR_ID), NOTE_ID))
                .isInstanceOf(NotFoundException.class);
        verify(apiAudit, never()).updateTicketNote(any(), anyBoolean(), any());
        verify(apiAudit, never()).deleteTicketNote(any(), any());
    }

    @Test
    void requireNote_personLimitedToA_noteOnTheirTicket_isFound() {
        signInScopedTo("org-a");
        TicketNote note = existingNote();
        when(ticketRepository.existsById(TICKET_ID)).thenReturn(true);

        assertThat(service.requireNote(NOTE_ID)).isSameAs(note);
    }

    @Test
    void requireNote_callerNotLimited_ticketIsNotLookedUp() {
        TicketNote note = existingNote();

        assertThat(service.requireNote(NOTE_ID)).isSameAs(note);
        verify(ticketRepository, never()).existsById(anyString());
    }

    @AfterEach
    void signOut() {
        SecurityContextHolder.clearContext();
    }

    private static void signInScopedTo(String... organizationIds) {
        AuthPrincipal principal = AuthPrincipal.builder().id(AUTHOR_ID).roles(List.of()).build();
        Access access = new Access.WithRole(PrincipalType.STAFF, BuiltInRole.TECHNICIAN.getId(),
                BuiltInRole.TECHNICIAN.getTemplateLevels(), CustomerScope.of(Set.of(organizationIds)));
        SecurityContextHolder.getContext().setAuthentication(new AccessAuthentication(principal, null, access));
    }

    private TicketNoteService audited() {
        AspectJProxyFactory proxyFactory = new AspectJProxyFactory(service);
        proxyFactory.addAspect(new AuditAspect(auditedMethodRunner, new AuditExpressions(new RelayIdCodec())));
        return proxyFactory.getProxy();
    }

    private TicketNote existingNote() {
        TicketNote note = note(OLD_TEXT);
        when(noteRepository.findById(NOTE_ID)).thenReturn(Optional.of(note));
        return note;
    }

    private static TicketNote note(String content) {
        return TicketNote.builder().id(NOTE_ID).ticketId(TICKET_ID).authorId(AUTHOR_ID).content(content).build();
    }

    private void runsTheAuditedWork() {
        when(apiAudit.updateTicketNote(any(), anyBoolean(), any()))
                .thenAnswer(invocation -> invocation.<Supplier<TicketNote>>getArgument(2).get());
    }

    private void runsTheAuditedDelete() {
        doAnswer(invocation -> {
            invocation.<Runnable>getArgument(1).run();
            return null;
        }).when(apiAudit).deleteTicketNote(any(), any());
    }

    private static AuthPrincipal admin(String id) {
        return AuthPrincipal.builder().id(id).actorType(ActorType.ADMIN).build();
    }

    private static AuthPrincipal agent() {
        return AuthPrincipal.builder().id("machine-1").actorType(ActorType.AGENT).build();
    }
}
