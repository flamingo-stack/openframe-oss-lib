package com.openframe.api.service.ticket;

import com.openframe.api.dto.ticket.CreateTicketInput;
import com.openframe.api.dto.ticket.TicketCreation;
import com.openframe.api.exception.ticket.TicketExternalRefConflictException;
import com.openframe.audit.test.RecordedAudit;
import com.openframe.data.document.audit.AuditAction;
import com.openframe.data.document.audit.AuditEvent;
import com.openframe.data.document.audit.AuditOutcome;
import com.openframe.data.document.ticket.Ticket;
import com.openframe.data.document.ticket.TicketExternalRef;
import com.openframe.data.document.ticket.TicketRepeatDigest;
import com.openframe.data.document.ticket.TicketStatusKind;
import com.openframe.data.repository.ticket.TicketRepository;
import com.openframe.security.authentication.ActorType;
import com.openframe.security.authentication.AuthPrincipal;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.dao.OptimisticLockingFailureException;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class TicketDedupServiceTest {

    private static final String KEY = "s1:alert-7";
    private static final String TICKET_ID = "t-1";
    private static final String TITLE = "Disk failing";
    private static final String DESCRIPTION = "SMART errors on disk 0";

    @Mock private TicketService ticketService;
    @Mock private TicketRepository ticketRepository;
    @Mock private TicketNoteService ticketNoteService;

    private final AuthPrincipal admin = AuthPrincipal.builder().id("admin-1").actorType(ActorType.ADMIN).build();

    private final RecordedAudit audit = RecordedAudit.withoutRecords();

    private TicketDedupService service;

    @BeforeEach
    void setUp() {
        service = new TicketDedupService(ticketService, ticketRepository, ticketNoteService, audit.runner());
        when(ticketRepository.recordRepeat(anyString(), any(Instant.class))).thenReturn(Optional.empty());
        when(ticketRepository.updateLastRepeatDigest(anyString(), any(), anyString())).thenReturn(true);
    }

    @Test
    void noOpenTicketWithTheKey_createsOne() {
        // setup
        Ticket created = Ticket.builder().id(TICKET_ID).dedupKey(KEY).repeatCount(0).build();
        CreateTicketInput input = alert(TITLE, DESCRIPTION);
        when(ticketService.createTicket(eq(admin), any())).thenReturn(created);

        // execution
        TicketCreation result = service.createOrRepeat(admin, input);

        // verifications
        assertThat(result.created()).isTrue();
        assertThat(result.ticket()).isSameAs(created);
        verify(ticketRepository).recordRepeat(eq(KEY), any(Instant.class));
        ArgumentCaptor<CreateTicketInput> passed = ArgumentCaptor.forClass(CreateTicketInput.class);
        verify(ticketService).createTicket(eq(admin), passed.capture());
        assertThat(passed.getValue().getDedupKey()).isEqualTo(KEY);
    }

    @Test
    void openTicketWithTheKey_repeatAddedToItAndNothingCreated() {
        // setup
        Ticket open = openTicket(TicketRepeatDigest.of(TITLE, DESCRIPTION));
        when(ticketRepository.recordRepeat(eq(KEY), any(Instant.class))).thenReturn(Optional.of(open));

        // execution
        TicketCreation result = service.createOrRepeat(admin, alertWithKey(" " + KEY + " ", TITLE, DESCRIPTION));

        // verifications
        assertThat(result.created()).isFalse();
        assertThat(result.ticket()).isSameAs(open);
        verify(ticketRepository).recordRepeat(eq(KEY), any(Instant.class));
        verify(ticketService, never()).createTicket(any(), any());
    }

    // A repeat must not overwrite the technician's work with what the alert carries.
    @Test
    void repeat_ignoresTheRepeatsOtherFields() {
        // setup
        Ticket open = openTicket(TicketRepeatDigest.of(TITLE, DESCRIPTION));
        when(ticketRepository.recordRepeat(eq(KEY), any(Instant.class))).thenReturn(Optional.of(open));
        CreateTicketInput repeat = CreateTicketInput.builder()
                .title(TITLE).description(DESCRIPTION).dedupKey(KEY)
                .statusId("st-other").deviceId("machine-9").organizationId("org-9").assigneeId("user-9")
                .tagIds(List.of("tag-9")).externalRef(new TicketExternalRef("halo", "1", null))
                .build();

        // execution
        TicketCreation result = service.createOrRepeat(admin, repeat);

        // verifications
        assertThat(result.ticket().getTitle()).isEqualTo(TITLE);
        assertThat(result.ticket().getStatusKind()).isEqualTo(TicketStatusKind.CUSTOM);
        verifyNoInteractions(ticketService);
        verify(ticketRepository, never()).findByExternalRefSystemAndExternalRefExternalId(any(), any());
    }

    @Test
    void repeat_sameContentAsTheTicket_noNote() {
        // setup
        Ticket open = openTicket(TicketRepeatDigest.of(TITLE, DESCRIPTION));
        when(ticketRepository.recordRepeat(eq(KEY), any(Instant.class))).thenReturn(Optional.of(open));

        // execution
        service.createOrRepeat(admin, alert(TITLE, DESCRIPTION));

        // verifications
        verifyNoInteractions(ticketNoteService);
        verify(ticketRepository, never()).updateLastRepeatDigest(any(), any(), any());
    }

    @Test
    void repeat_changedContent_noteWithTitleAndDescriptionAndDigestUpdated() {
        // setup
        Ticket open = openTicket(TicketRepeatDigest.of(TITLE, DESCRIPTION));
        when(ticketRepository.recordRepeat(eq(KEY), any(Instant.class))).thenReturn(Optional.of(open));

        // execution
        service.createOrRepeat(admin, alert("Disk failed", "Disk 0 is offline"));

        // verifications
        ArgumentCaptor<String> note = ArgumentCaptor.forClass(String.class);
        verify(ticketNoteService).addNote(eq(admin), eq(TICKET_ID), note.capture());
        assertThat(note.getValue()).contains("Disk failed").contains("Disk 0 is offline");
        String changed = TicketRepeatDigest.of("Disk failed", "Disk 0 is offline");
        verify(ticketRepository).updateLastRepeatDigest(TICKET_ID, TicketRepeatDigest.of(TITLE, DESCRIPTION), changed);
    }

    // Two repeats with the same new text at once: only the one that records the digest adds the note.
    @Test
    void repeat_changedContentButAConcurrentRepeatRecordedItFirst_noNote() {
        // setup
        Ticket open = openTicket(TicketRepeatDigest.of(TITLE, DESCRIPTION));
        when(ticketRepository.recordRepeat(eq(KEY), any(Instant.class))).thenReturn(Optional.of(open));
        when(ticketRepository.updateLastRepeatDigest(anyString(), any(), anyString())).thenReturn(false);

        // execution
        TicketCreation result = service.createOrRepeat(admin, alert("Disk failed", "Disk 0 is offline"));

        // verifications
        assertThat(result.created()).isFalse();
        verifyNoInteractions(ticketNoteService);
    }

    @Test
    void repeatsWithTheSameChangedContent_oneNote() {
        // setup — the second repeat finds the digest the first one recorded
        Ticket first = openTicket(TicketRepeatDigest.of(TITLE, DESCRIPTION));
        Ticket second = openTicket(TicketRepeatDigest.of("Disk failed", "Disk 0 is offline"));
        when(ticketRepository.recordRepeat(eq(KEY), any(Instant.class))).thenReturn(Optional.of(first), Optional.of(second));

        // execution
        service.createOrRepeat(admin, alert("Disk failed", "Disk 0 is offline"));
        service.createOrRepeat(admin, alert("Disk failed", "Disk 0 is offline"));

        // verifications
        verify(ticketNoteService, times(1)).addNote(any(), any(), any());
    }

    // Creating a ticket is what notifies; a repeat never reaches it.
    @Test
    void repeat_sendsNoCreationNotifications() {
        // setup
        Ticket open = openTicket(TicketRepeatDigest.of(TITLE, DESCRIPTION));
        when(ticketRepository.recordRepeat(eq(KEY), any(Instant.class))).thenReturn(Optional.of(open));

        // execution
        service.createOrRepeat(admin, alert(TITLE, DESCRIPTION));

        // verifications
        verify(ticketService, never()).createTicket(any(), any());
        verify(ticketService, never()).createSystemTicket(any());
    }

    // Two identical alerts at once: both miss the lookup, the index stops the second create.
    @Test
    void createLosesTheRaceToTheIndex_treatedAsARepeat() {
        // setup
        Ticket winner = openTicket(TicketRepeatDigest.of(TITLE, DESCRIPTION));
        when(ticketRepository.recordRepeat(eq(KEY), any(Instant.class)))
                .thenReturn(Optional.empty(), Optional.of(winner));
        when(ticketService.createTicket(any(), any())).thenThrow(new DuplicateKeyException("tenant_open_dedup_key"));

        // execution
        TicketCreation result = service.createOrRepeat(admin, alert(TITLE, DESCRIPTION));

        // verifications
        assertThat(result.created()).isFalse();
        assertThat(result.ticket()).isSameAs(winner);
    }

    // A duplicate from another index (e.g. externalRef) with no open key holder is not a repeat.
    // Inside the outbox transaction the loser meets the winner's uncommitted insert: a write conflict, not a duplicate.
    @Test
    void createLosesTheRaceAsAWriteConflict_treatedAsARepeat() {
        // setup
        Ticket winner = openTicket(TicketRepeatDigest.of(TITLE, DESCRIPTION));
        when(ticketRepository.recordRepeat(eq(KEY), any(Instant.class)))
                .thenReturn(Optional.empty(), Optional.of(winner));
        when(ticketService.createTicket(any(), any())).thenThrow(new OptimisticLockingFailureException("write conflict"));

        // execution
        TicketCreation result = service.createOrRepeat(admin, alert(TITLE, DESCRIPTION));

        // verifications
        assertThat(result.created()).isFalse();
        assertThat(result.ticket()).isSameAs(winner);
    }

    // An alert with the same externalRef meets the winner's reference first: the ref check or the save behind it.
    @Test
    void createLosesTheRaceOnTheExternalRef_treatedAsARepeat() {
        // setup
        Ticket winner = openTicket(TicketRepeatDigest.of(TITLE, DESCRIPTION));
        when(ticketRepository.recordRepeat(eq(KEY), any(Instant.class)))
                .thenReturn(Optional.empty(), Optional.of(winner));
        when(ticketService.createTicket(any(), any())).thenThrow(new TicketExternalRefConflictException("winner"));

        // execution
        TicketCreation result = service.createOrRepeat(admin, alert(TITLE, DESCRIPTION));

        // verifications
        assertThat(result.created()).isFalse();
        assertThat(result.ticket()).isSameAs(winner);
    }

    @Test
    void createHitsAWriteConflictButNoOpenTicketHoldsTheKey_conflictRethrown() {
        // setup
        OptimisticLockingFailureException conflict = new OptimisticLockingFailureException("write conflict");
        when(ticketService.createTicket(any(), any())).thenThrow(conflict);

        // execution
        Throwable thrown = catchThrowable(() -> service.createOrRepeat(admin, alert(TITLE, DESCRIPTION)));

        // verifications
        assertThat(thrown).isSameAs(conflict);
    }

    @Test
    void createHitsADuplicateButNoOpenTicketHoldsTheKey_duplicateRethrown() {
        // setup
        DuplicateKeyException duplicate = new DuplicateKeyException("tenant_external_ref");
        when(ticketService.createTicket(any(), any())).thenThrow(duplicate);

        // execution
        Throwable thrown = catchThrowable(() -> service.createOrRepeat(admin, alert(TITLE, DESCRIPTION)));

        // verifications
        assertThat(thrown).isSameAs(duplicate);
        verify(ticketRepository, times(2)).recordRepeat(eq(KEY), any(Instant.class));
        verifyNoInteractions(ticketNoteService);
    }

    @Test
    void noDedupKey_createsAsBeforeWithoutARepeatLookup() {
        // setup
        CreateTicketInput input = CreateTicketInput.builder().title("Printer").build();
        Ticket created = Ticket.builder().id(TICKET_ID).build();
        when(ticketService.createTicket(eq(admin), any())).thenReturn(created);

        // execution
        TicketCreation result = service.createOrRepeat(admin, input);

        // verifications
        assertThat(result.created()).isTrue();
        assertThat(result.ticket()).isSameAs(created);
        verify(ticketService).createTicket(admin, input);
        verify(ticketRepository, never()).recordRepeat(any(), any());
    }

    @ParameterizedTest
    @MethodSource("lostRaces")
    void createLosesTheRace_noFailedCreateIsAudited(RuntimeException lost) {
        // setup
        Ticket winner = openTicket(TicketRepeatDigest.of(TITLE, DESCRIPTION));
        when(ticketRepository.recordRepeat(eq(KEY), any(Instant.class)))
                .thenReturn(Optional.empty(), Optional.of(winner));
        auditedCreateFailsWith(lost);

        // execution
        TicketCreation result = service.createOrRepeat(admin, alert(TITLE, DESCRIPTION));

        // verifications
        assertThat(result.created()).isFalse();
        assertThat(audit.events()).isEmpty();
    }

    private static Stream<RuntimeException> lostRaces() {
        return Stream.of(new DuplicateKeyException("tenant_open_dedup_key"),
                new OptimisticLockingFailureException("write conflict"),
                new TicketExternalRefConflictException("winner"));
    }

    @Test
    void createHitsADuplicateButNoOpenTicketHoldsTheKey_oneFailedCreateIsAudited() {
        // setup
        auditedCreateFailsWith(new DuplicateKeyException("tenant_external_ref"));

        // execution
        catchThrowable(() -> service.createOrRepeat(admin, alert(TITLE, DESCRIPTION)));

        // verifications
        assertFailedCreateAudited();
    }

    @Test
    void createFailsForAnotherReason_oneFailedCreateIsAuditedAndNoRepeatIsLookedUp() {
        // setup
        IllegalStateException broken = new IllegalStateException("status lookup broke");
        auditedCreateFailsWith(broken);

        // execution
        Throwable thrown = catchThrowable(() -> service.createOrRepeat(admin, alert(TITLE, DESCRIPTION)));

        // verifications
        assertThat(thrown).isSameAs(broken);
        assertFailedCreateAudited();
        verify(ticketRepository, times(1)).recordRepeat(eq(KEY), any(Instant.class));
    }

    @Test
    void repeatOnlyRaisesTheCounter_nothingIsAudited() {
        // setup
        Ticket open = openTicket(TicketRepeatDigest.of(TITLE, DESCRIPTION));
        when(ticketRepository.recordRepeat(eq(KEY), any(Instant.class))).thenReturn(Optional.of(open));

        // execution
        service.createOrRepeat(admin, alert(TITLE, DESCRIPTION));

        // verifications
        assertThat(audit.events()).isEmpty();
    }

    private void auditedCreateFailsWith(RuntimeException failure) {
        when(ticketService.createTicket(any(), any())).thenAnswer(_ ->
                audit.runner().run(AuditAction.TICKET_CREATE, null, () -> {
                    throw failure;
                }));
    }

    private void assertFailedCreateAudited() {
        assertThat(audit.events()).singleElement()
                .extracting(AuditEvent::getAction, AuditEvent::getOutcome)
                .containsExactly("ticket.create", AuditOutcome.FAILURE);
    }

    private static CreateTicketInput alert(String title, String description) {
        return alertWithKey(KEY, title, description);
    }

    private static CreateTicketInput alertWithKey(String key, String title, String description) {
        return CreateTicketInput.builder().title(title).description(description).dedupKey(key).build();
    }

    private static Ticket openTicket(String digest) {
        return Ticket.builder()
                .id(TICKET_ID)
                .title(TITLE)
                .description(DESCRIPTION)
                .statusKind(TicketStatusKind.CUSTOM)
                .dedupKey(KEY)
                .dedupKeyActive(true)
                .repeatCount(1)
                .lastRepeatDigest(digest)
                .build();
    }
}
