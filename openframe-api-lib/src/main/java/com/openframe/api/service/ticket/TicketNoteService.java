package com.openframe.api.service.ticket;

import com.openframe.api.exception.ticket.TicketNotFoundException;
import com.openframe.api.service.ApiAudit;
import com.openframe.audit.AuditDetail;
import com.openframe.audit.Audited;
import com.openframe.core.exception.ErrorCode;
import com.openframe.core.exception.ForbiddenException;
import com.openframe.core.exception.NotFoundException;
import com.openframe.data.document.ticket.TicketNote;
import com.openframe.data.repository.ticket.TicketNoteRepository;
import com.openframe.data.repository.ticket.TicketRepository;
import com.openframe.security.access.CallerCustomers;
import com.openframe.security.authentication.AuthPrincipal;
import jakarta.validation.constraints.NotBlank;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.validation.annotation.Validated;

import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import static com.openframe.api.util.AuthPrincipalUtils.validateAdminAccess;
import static com.openframe.data.document.audit.AuditAction.TICKET_NOTE_ADD;
import static com.openframe.data.document.audit.AuditDetailKey.NOTE_IDS;

@Service
@Slf4j
@Validated
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class TicketNoteService {

    private final TicketNoteRepository noteRepository;
    private final TicketRepository ticketRepository;
    private final TicketActivityService ticketActivityService;
    private final ApiAudit apiAudit;

    @Transactional
    @Audited(action = TICKET_NOTE_ADD, targetId = "#ticketId", compare = false,
            details = @AuditDetail(key = NOTE_IDS, value = "{#result.id}"))
    public TicketNote addNote(AuthPrincipal principal, @NotBlank String ticketId, @NotBlank String content) {
        validateAdminAccess(principal);
        validateTicketExists(ticketId);
        log.info("Adding note to ticket {} by: {}", ticketId, principal.getDisplayName());
        TicketNote note = TicketNote.builder()
                .ticketId(ticketId)
                .content(content)
                .authorId(principal.getId())
                .build();
        TicketNote saved = noteRepository.save(note);
        ticketActivityService.recordActivity(ticketId);
        return saved;
    }

    @Transactional
    public TicketNote saveSystemNote(TicketNote note) {
        return noteRepository.save(note);
    }

    @Transactional
    public TicketNote updateNote(AuthPrincipal principal, @NotBlank String noteId, @NotBlank String content) {
        log.info("Updating note {} by: {}", noteId, principal.getDisplayName());
        TicketNote note = requireNote(noteId);
        return apiAudit.updateTicketNote(note, content, () -> update(principal, note, content));
    }

    private TicketNote update(AuthPrincipal principal, TicketNote note, String content) {
        validateAdminAccess(principal);
        requireAuthor(note, principal, "Only the author can update this note");
        boolean changed = !content.equals(note.getContent());
        note.setContent(content);
        TicketNote saved = noteRepository.save(note);
        if (changed) {
            ticketActivityService.recordActivity(note.getTicketId());
        }
        return saved;
    }

    @Transactional
    public void deleteNote(AuthPrincipal principal, @NotBlank String noteId) {
        log.info("Deleting note {} by: {}", noteId, principal.getDisplayName());
        TicketNote note = requireNote(noteId);
        apiAudit.deleteTicketNote(note, () -> delete(principal, note));
        log.info("Note deleted: {}", noteId);
    }

    private void delete(AuthPrincipal principal, TicketNote note) {
        validateAdminAccess(principal);
        requireAuthor(note, principal, "Only the author can delete this note");
        noteRepository.delete(note);
        ticketActivityService.recordActivity(note.getTicketId());
    }

    private static void requireAuthor(TicketNote note, AuthPrincipal principal, String message) {
        if (!note.getAuthorId().equals(principal.getId())) {
            throw new ForbiddenException(ErrorCode.OPERATION_NOT_ALLOWED, message);
        }
    }

    public List<List<TicketNote>> getNotesByTicketIds(List<String> ticketIds) {
        log.debug("Batch loading notes for {} tickets", ticketIds.size());
        List<TicketNote> notes = noteRepository.findByTicketIdIn(ticketIds);
        Map<String, List<TicketNote>> notesByTicketId = notes.stream()
                .collect(Collectors.groupingBy(TicketNote::getTicketId));
        return ticketIds.stream()
                .map(ticketId -> notesByTicketId.getOrDefault(ticketId, List.of()))
                .toList();
    }

    /**
     * The note, by id. Notes carry no customer of their own: for a person limited to some customers a note whose
     * ticket they cannot see is not found, as the ticket itself is not. A caller who is not limited is not checked.
     */
    public TicketNote requireNote(String noteId) {
        TicketNote note = noteRepository.findById(noteId).orElseThrow(() -> noteNotFound(noteId));
        requireVisible(note);
        return note;
    }

    /** Refuses a note whose ticket the caller cannot see, as if there were no such note. */
    public void requireVisible(TicketNote note) {
        if (CallerCustomers.restriction().isPresent() && !ticketRepository.existsById(note.getTicketId())) {
            throw noteNotFound(note.getId());
        }
    }

    private static NotFoundException noteNotFound(String noteId) {
        return new NotFoundException(ErrorCode.TICKET_NOTE_NOT_FOUND, "Note not found: " + noteId);
    }

    private void validateTicketExists(String ticketId) {
        if (!ticketRepository.existsById(ticketId)) {
            throw new TicketNotFoundException(ticketId);
        }
    }
}
