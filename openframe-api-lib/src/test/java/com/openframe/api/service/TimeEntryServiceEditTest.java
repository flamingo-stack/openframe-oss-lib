package com.openframe.api.service;

import com.openframe.api.dto.timetracking.CreateTimeEntryCommand;
import com.openframe.api.dto.timetracking.UpdateTimeEntryCommand;
import com.openframe.api.dto.timetracking.UpdateTimeEntryCommand.UpdateTimeEntryCommandBuilder;
import com.openframe.core.exception.ErrorCode;
import com.openframe.core.exception.ForbiddenException;
import com.openframe.core.exception.ValidationException;
import com.openframe.data.document.timetracking.TimeEntry;
import com.openframe.data.repository.timetracking.TimeEntryRepository;
import com.openframe.security.authentication.AuthPrincipal;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowableOfType;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class TimeEntryServiceEditTest {

    private static final String ENTRY_ID = "entry-1";
    private static final String OWNER_ID = "user-1";
    private static final String EDITOR_ID = "admin-1";
    private static final String OTHER_ID = "user-2";
    private static final String TICKET_ID = "ticket-1";
    private static final AuthPrincipal ADMIN = principal(EDITOR_ID, List.of("ADMIN"));
    private static final AuthPrincipal AUTHOR = principal(OWNER_ID, List.of());
    private static final AuthPrincipal TECHNICIAN = principal(OTHER_ID, List.of());

    @Mock private TimeEntryRepository timeEntryRepository;
    @Mock private TicketQueryService ticketQueryService;

    @Captor private ArgumentCaptor<TimeEntry> entryCaptor;

    @InjectMocks private TimeEntryService service;

    @Test
    void updateTimeEntry_sameStartAndDuration_keepsTheEndTime() {
        givenEditable();

        TimeEntry saved = service.updateTimeEntry(ADMIN, edit()
                .startedAt(Instant.parse("2026-11-20T09:00:00Z"))
                .durationSeconds(3000L)
                .build());

        assertThat(saved.getEndedAt()).isEqualTo(Instant.parse("2026-11-20T10:00:00Z"));
    }

    @Test
    void updateTimeEntry_newStart_endsTheStoredDurationLater() {
        givenEditable();

        TimeEntry saved = service.updateTimeEntry(ADMIN, edit()
                .startedAt(Instant.parse("2026-11-20T10:00:00Z"))
                .build());

        assertThat(saved).extracting(TimeEntry::getStartedAt, TimeEntry::getEndedAt)
                .containsExactly(Instant.parse("2026-11-20T10:00:00Z"), Instant.parse("2026-11-20T10:50:00Z"));
    }

    @Test
    void updateTimeEntry_newDuration_endsThatLongAfterTheStoredStart() {
        givenEditable();

        TimeEntry saved = service.updateTimeEntry(ADMIN, edit().durationSeconds(1800L).build());

        assertThat(saved).extracting(TimeEntry::getStartedAt, TimeEntry::getDurationSeconds, TimeEntry::getEndedAt)
                .containsExactly(Instant.parse("2026-11-20T09:00:00Z"), 1800L, Instant.parse("2026-11-20T09:30:00Z"));
    }

    @Test
    void updateTimeEntry_zeroDuration_isRefused() {
        givenStored(completedEntry());

        assertThatThrownBy(() -> service.updateTimeEntry(ADMIN, edit().durationSeconds(0L).build()))
                .isInstanceOf(ValidationException.class)
                .hasMessage("Duration must be positive");
    }

    @Test
    void unlinkTicketFromTimeEntry_linkedEntry_clearsTheTicketIdNumberAndTitle() {
        givenEditable();

        TimeEntry saved = service.unlinkTicketFromTimeEntry(ADMIN, ENTRY_ID);

        assertThat(saved).extracting(TimeEntry::getTicketId, TimeEntry::getTicketNumber, TimeEntry::getTicketTitle,
                        TimeEntry::getLastModifiedBy)
                .containsExactly(null, null, null, EDITOR_ID);
    }

    @Test
    void createTimeEntry_ownTimeWithoutAdminRole_saved() {
        // setup
        CreateTimeEntryCommand cmd = createFor(OWNER_ID);
        when(timeEntryRepository.save(any(TimeEntry.class))).thenAnswer(invocation -> invocation.getArgument(0));

        // execution
        TimeEntry saved = service.createTimeEntry(AUTHOR, cmd);

        // verifications
        assertThat(saved).extracting(TimeEntry::getUserId, TimeEntry::getCreatedBy)
                .containsExactly(OWNER_ID, OWNER_ID);
    }

    @ParameterizedTest
    @MethodSource("adminRoles")
    void createTimeEntry_forAnotherUserByAdminOrOwner_saved(String role) {
        // setup
        AuthPrincipal admin = principal(EDITOR_ID, List.of(role));
        CreateTimeEntryCommand cmd = createFor(OWNER_ID);
        when(timeEntryRepository.save(any(TimeEntry.class))).thenAnswer(invocation -> invocation.getArgument(0));

        // execution
        TimeEntry saved = service.createTimeEntry(admin, cmd);

        // verifications
        assertThat(saved).extracting(TimeEntry::getUserId, TimeEntry::getCreatedBy)
                .containsExactly(OWNER_ID, EDITOR_ID);
    }

    @ParameterizedTest
    @MethodSource("principalsWithoutAdminRole")
    void createTimeEntry_forAnotherUserWithoutAdminRole_forbidden(AuthPrincipal actor) {
        // setup
        CreateTimeEntryCommand cmd = createFor(OWNER_ID);

        // execution
        ForbiddenException exception = catchForbidden(() -> service.createTimeEntry(actor, cmd));

        // verifications
        assertThat(exception)
                .hasMessage("Only an admin can log time for another user")
                .extracting(ForbiddenException::getErrorCode)
                .isEqualTo(ErrorCode.OPERATION_NOT_ALLOWED);
        verify(timeEntryRepository, never()).save(any(TimeEntry.class));
    }

    @Test
    void updateTimeEntry_ownEntryWithoutAdminRole_saved() {
        // setup
        givenEditable();
        UpdateTimeEntryCommand cmd = edit().notes("Swapped the drum").build();

        // execution
        TimeEntry saved = service.updateTimeEntry(AUTHOR, cmd);

        // verifications
        assertThat(saved).extracting(TimeEntry::getNotes, TimeEntry::getLastModifiedBy)
                .containsExactly("Swapped the drum", OWNER_ID);
    }

    @Test
    void updateTimeEntry_ownEntryNamingThemselves_saved() {
        // setup
        givenEditable();
        UpdateTimeEntryCommand cmd = edit().userId(OWNER_ID).build();

        // execution
        TimeEntry saved = service.updateTimeEntry(AUTHOR, cmd);

        // verifications
        assertThat(saved.getUserId()).isEqualTo(OWNER_ID);
    }

    @Test
    void updateTimeEntry_entryOfAnotherUserWithoutAdminRole_forbidden() {
        // setup
        givenStored(completedEntry());
        UpdateTimeEntryCommand cmd = edit().notes("Not my entry").build();

        // execution
        ForbiddenException exception = catchForbidden(() -> service.updateTimeEntry(TECHNICIAN, cmd));

        // verifications
        assertThat(exception).hasMessage("Only the author or an admin can edit this time entry");
        verify(timeEntryRepository, never()).save(any(TimeEntry.class));
    }

    @Test
    void updateTimeEntry_reassignOwnEntryWithoutAdminRole_forbidden() {
        // setup
        givenStored(completedEntry());
        UpdateTimeEntryCommand cmd = edit().userId(OTHER_ID).build();

        // execution
        ForbiddenException exception = catchForbidden(() -> service.updateTimeEntry(AUTHOR, cmd));

        // verifications
        assertThat(exception).hasMessage("Only the author or an admin can edit this time entry");
        verify(timeEntryRepository, never()).save(any(TimeEntry.class));
    }

    @ParameterizedTest
    @MethodSource("adminRoles")
    void updateTimeEntry_reassignByAdminOrOwner_savedForTheNewUser(String role) {
        // setup
        givenEditable();
        AuthPrincipal admin = principal(EDITOR_ID, List.of(role));
        UpdateTimeEntryCommand cmd = edit().userId(OTHER_ID).build();

        // execution
        TimeEntry saved = service.updateTimeEntry(admin, cmd);

        // verifications
        assertThat(saved).extracting(TimeEntry::getUserId, TimeEntry::getLastModifiedBy)
                .containsExactly(OTHER_ID, EDITOR_ID);
    }

    @Test
    void unlinkTicketFromTimeEntry_ownEntryWithoutAdminRole_saved() {
        // setup
        givenEditable();

        // execution
        TimeEntry saved = service.unlinkTicketFromTimeEntry(AUTHOR, ENTRY_ID);

        // verifications
        assertThat(saved).extracting(TimeEntry::getTicketId, TimeEntry::getLastModifiedBy)
                .containsExactly(null, OWNER_ID);
    }

    @Test
    void unlinkTicketFromTimeEntry_entryOfAnotherUserWithoutAdminRole_forbidden() {
        // setup
        givenStored(completedEntry());

        // execution
        ForbiddenException exception = catchForbidden(() -> service.unlinkTicketFromTimeEntry(TECHNICIAN, ENTRY_ID));

        // verifications
        assertThat(exception).hasMessage("Only the author or an admin can edit this time entry");
        verify(timeEntryRepository, never()).save(any(TimeEntry.class));
    }

    @Test
    void deleteTimeEntry_ownEntryWithoutAdminRole_deleted() {
        // setup
        givenStored(completedEntry());

        // execution
        boolean deleted = service.deleteTimeEntry(AUTHOR, ENTRY_ID);

        // verifications
        assertThat(deleted).isTrue();
        verify(timeEntryRepository).delete(entryCaptor.capture());
        assertThat(entryCaptor.getValue().getId()).isEqualTo(ENTRY_ID);
    }

    @ParameterizedTest
    @MethodSource("adminRoles")
    void deleteTimeEntry_entryOfAnotherUserByAdminOrOwner_deleted(String role) {
        // setup
        givenStored(completedEntry());
        AuthPrincipal admin = principal(EDITOR_ID, List.of(role));

        // execution
        boolean deleted = service.deleteTimeEntry(admin, ENTRY_ID);

        // verifications
        assertThat(deleted).isTrue();
        verify(timeEntryRepository).delete(entryCaptor.capture());
        assertThat(entryCaptor.getValue().getId()).isEqualTo(ENTRY_ID);
    }

    @ParameterizedTest
    @MethodSource("principalsWithoutAdminRole")
    void deleteTimeEntry_entryOfAnotherUserWithoutAdminRole_forbidden(AuthPrincipal actor) {
        // setup
        givenStored(completedEntry());

        // execution
        ForbiddenException exception = catchForbidden(() -> service.deleteTimeEntry(actor, ENTRY_ID));

        // verifications
        assertThat(exception).hasMessage("Only the author or an admin can delete this time entry");
        verify(timeEntryRepository, never()).delete(any(TimeEntry.class));
    }

    @Test
    void deleteTimeEntry_missingEntry_returnsFalse() {
        // setup
        when(timeEntryRepository.findById(ENTRY_ID)).thenReturn(Optional.empty());

        // execution
        boolean deleted = service.deleteTimeEntry(TECHNICIAN, ENTRY_ID);

        // verifications
        assertThat(deleted).isFalse();
        verify(timeEntryRepository, never()).delete(any(TimeEntry.class));
    }

    private void givenStored(TimeEntry entry) {
        when(timeEntryRepository.findById(ENTRY_ID)).thenReturn(Optional.of(entry));
    }

    private void givenEditable() {
        TimeEntry entry = completedEntry();
        givenStored(entry);
        when(timeEntryRepository.save(entry)).thenReturn(entry);
    }

    private static ForbiddenException catchForbidden(ThrowingCallable call) {
        return catchThrowableOfType(ForbiddenException.class, call);
    }

    private static AuthPrincipal principal(String id, List<String> roles) {
        return AuthPrincipal.builder().id(id).roles(roles).build();
    }

    private static Stream<String> adminRoles() {
        return Stream.of("ADMIN", "OWNER");
    }

    private static Stream<AuthPrincipal> principalsWithoutAdminRole() {
        return Stream.of(
                principal(OTHER_ID, List.of()),
                principal(OTHER_ID, null),
                principal(OTHER_ID, List.of("AGENT")));
    }

    private static CreateTimeEntryCommand createFor(String userId) {
        return CreateTimeEntryCommand.builder()
                .userId(userId)
                .notes("Replaced the toner")
                .startedAt(Instant.parse("2026-11-20T09:00:00Z"))
                .durationSeconds(3000L)
                .build();
    }

    private static UpdateTimeEntryCommandBuilder edit() {
        return UpdateTimeEntryCommand.builder().id(ENTRY_ID);
    }

    private static TimeEntry completedEntry() {
        return TimeEntry.builder()
                .id(ENTRY_ID)
                .userId(OWNER_ID)
                .ticketId(TICKET_ID)
                .ticketNumber(42)
                .ticketTitle("Printer is on fire")
                .organizationId("org-1")
                .notes("Replaced the toner")
                .startedAt(Instant.parse("2026-11-20T09:00:00Z"))
                .endedAt(Instant.parse("2026-11-20T10:00:00Z"))
                .durationSeconds(3000)
                .breakSeconds(600)
                .lastModifiedBy(OWNER_ID)
                .build();
    }
}
