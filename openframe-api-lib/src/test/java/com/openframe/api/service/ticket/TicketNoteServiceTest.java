package com.openframe.api.service.ticket;

import com.openframe.api.service.ApiAudit;
import com.openframe.core.exception.ForbiddenException;
import com.openframe.data.document.ticket.TicketNote;
import com.openframe.data.repository.ticket.TicketNoteRepository;
import com.openframe.security.authentication.ActorType;
import com.openframe.security.authentication.AuthPrincipal;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.Optional;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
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
    @Mock private ApiAudit apiAudit;
    @InjectMocks private TicketNoteService service;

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

        verify(apiAudit).updateTicketNote(eq(note), eq(NEW_TEXT), any());
    }

    @Test
    void updateNote_sameContent_storesNoEvent() {
        TicketNote note = existingNote();
        runsTheAuditedWork();

        service.updateNote(admin(AUTHOR_ID), NOTE_ID, OLD_TEXT);

        verify(apiAudit).updateTicketNote(eq(note), eq(OLD_TEXT), any());
    }

    @Test
    void updateNote_callerNotAdmin_isRefusedInsideTheAuditedRun() {
        TicketNote note = existingNote();
        runsTheAuditedWork();

        assertThatThrownBy(() -> service.updateNote(agent(), NOTE_ID, NEW_TEXT))
                .isInstanceOf(ForbiddenException.class)
                .hasMessage("Operation requires ADMIN access");
        verify(apiAudit).updateTicketNote(eq(note), eq(NEW_TEXT), any());
        verify(noteRepository, never()).save(note);
    }

    @Test
    void updateNote_callerNotTheAuthor_isRefusedInsideTheAuditedRun() {
        TicketNote note = existingNote();
        runsTheAuditedWork();

        assertThatThrownBy(() -> service.updateNote(admin("user-2"), NOTE_ID, NEW_TEXT))
                .isInstanceOf(ForbiddenException.class)
                .hasMessage("Only the author can update this note");
        verify(apiAudit).updateTicketNote(eq(note), eq(NEW_TEXT), any());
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

    private TicketNote existingNote() {
        TicketNote note = note(OLD_TEXT);
        when(noteRepository.findById(NOTE_ID)).thenReturn(Optional.of(note));
        return note;
    }

    private static TicketNote note(String content) {
        return TicketNote.builder().id(NOTE_ID).ticketId(TICKET_ID).authorId(AUTHOR_ID).content(content).build();
    }

    private void runsTheAuditedWork() {
        when(apiAudit.updateTicketNote(any(), any(), any()))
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
