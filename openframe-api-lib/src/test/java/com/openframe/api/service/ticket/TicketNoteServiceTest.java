package com.openframe.api.service.ticket;

import com.openframe.api.exception.ticket.TicketNotFoundException;
import com.openframe.audit.AuditCall;
import com.openframe.audit.AuditedMethodRunner;
import com.openframe.audit.AuditedWork;
import com.openframe.core.exception.ForbiddenException;
import com.openframe.core.exception.NotFoundException;
import com.openframe.data.document.ticket.TicketNote;
import com.openframe.data.repository.ticket.TicketNoteRepository;
import com.openframe.data.repository.ticket.TicketRepository;
import com.openframe.security.authentication.ActorType;
import com.openframe.security.authentication.AuthPrincipal;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.InOrder;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import static com.openframe.data.document.audit.AuditAction.TICKET_NOTE_DELETE;
import static com.openframe.data.document.audit.AuditTargetType.TICKET;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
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
    @Mock private AuditedMethodRunner auditedMethodRunner;
    @InjectMocks private TicketNoteService service;
    @Captor private ArgumentCaptor<AuditCall> callCaptor;

    @Test
    void saveSystemNote_noteWithItsOwnId_savedAsGiven() {
        // setup
        TicketNote note = TicketNote.builder().id(NOTE_ID).ticketId(TICKET_ID).content(OLD_TEXT).build();
        when(noteRepository.save(note)).thenReturn(note);

        // execution
        TicketNote saved = service.saveSystemNote(note);

        // verifications
        assertThat(saved).isSameAs(note);
    }

    @Test
    void updateNote_newContent_storesTheEvent() {
        TicketNote note = existingNote();
        runsTheAuditedWork();

        service.updateNote(admin(AUTHOR_ID), NOTE_ID, NEW_TEXT);

        assertThat(capturedCall().storeIf().test(note)).isTrue();
    }

    @Test
    void updateNote_sameContent_storesNoEvent() {
        TicketNote note = existingNote();
        runsTheAuditedWork();

        service.updateNote(admin(AUTHOR_ID), NOTE_ID, OLD_TEXT);

        assertThat(capturedCall().storeIf().test(note)).isFalse();
    }

    @Test
    void updateNote_callerNotAdmin_isRefusedInsideTheAuditedRun() {
        TicketNote note = existingNote();
        runsTheAuditedWork();

        assertThatThrownBy(() -> service.updateNote(agent(), NOTE_ID, NEW_TEXT))
                .isInstanceOf(ForbiddenException.class)
                .hasMessage("Operation requires ADMIN access");
        verify(auditedMethodRunner).run(any(AuditCall.class), any());
        verify(noteRepository, never()).save(note);
    }

    @Test
    void updateNote_callerNotTheAuthor_isRefusedInsideTheAuditedRun() {
        TicketNote note = existingNote();
        runsTheAuditedWork();

        assertThatThrownBy(() -> service.updateNote(admin("user-2"), NOTE_ID, NEW_TEXT))
                .isInstanceOf(ForbiddenException.class)
                .hasMessage("Only the author can update this note");
        verify(auditedMethodRunner).run(any(AuditCall.class), any());
        verify(noteRepository, never()).save(note);
    }

    @Test
    void deleteNote_callerNotAdmin_isRefusedInsideTheAuditedRun() {
        TicketNote note = existingNote();
        runsTheAuditedDelete();

        assertThatThrownBy(() -> service.deleteNote(agent(), NOTE_ID))
                .isInstanceOf(ForbiddenException.class)
                .hasMessage("Operation requires ADMIN access");
        verifyAuditedDelete();
        verify(noteRepository, never()).delete(note);
    }

    @Test
    void deleteNote_callerNotTheAuthor_isRefusedInsideTheAuditedRun() {
        TicketNote note = existingNote();
        runsTheAuditedDelete();

        assertThatThrownBy(() -> service.deleteNote(admin("user-2"), NOTE_ID))
                .isInstanceOf(ForbiddenException.class)
                .hasMessage("Only the author can delete this note");
        verifyAuditedDelete();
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
    void updateNote_newContent_returnsNoteWithNewContent() {
        TicketNote note = existingNote();
        runsTheAuditedWork();
        when(noteRepository.save(note)).thenAnswer(invocation -> invocation.getArgument(0));

        TicketNote updated = service.updateNote(admin(AUTHOR_ID), NOTE_ID, NEW_TEXT);

        assertThat(updated).isSameAs(note);
        assertThat(updated.getContent()).isEqualTo(NEW_TEXT);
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
        when(auditedMethodRunner.run(any(AuditCall.class), any()))
                .thenAnswer(invocation -> invocation.<AuditedWork<?, ?>>getArgument(1).run());
    }

    private void runsTheAuditedDelete() {
        doAnswer(invocation -> {
            invocation.<Runnable>getArgument(1).run();
            return null;
        }).when(auditedMethodRunner).runWithoutResult(any(AuditCall.class), any());
    }

    private void verifyAuditedDelete() {
        verify(auditedMethodRunner).runWithoutResult(callCaptor.capture(), any());
        assertThat(callCaptor.getValue())
                .extracting(AuditCall::action, AuditCall::targetType, call -> call.targetIdBeforeCall().get(),
                        call -> call.detailsFromResult().apply(null), AuditCall::compare)
                .containsExactly(TICKET_NOTE_DELETE, TICKET, TICKET_ID, Map.of("noteIds", List.of(NOTE_ID)), false);
    }

    private AuditCall capturedCall() {
        verify(auditedMethodRunner).run(callCaptor.capture(), any());
        return callCaptor.getValue();
    }

    private static AuthPrincipal admin(String id) {
        return AuthPrincipal.builder().id(id).actorType(ActorType.ADMIN).build();
    }

    private static AuthPrincipal agent() {
        return AuthPrincipal.builder().id("machine-1").actorType(ActorType.AGENT).build();
    }
}
