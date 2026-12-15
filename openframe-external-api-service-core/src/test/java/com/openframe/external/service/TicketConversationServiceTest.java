package com.openframe.external.service;

import com.openframe.api.dto.ticket.conversation.ConversationAuthor;
import com.openframe.api.dto.ticket.conversation.ConversationAuthorRole;
import com.openframe.api.dto.ticket.conversation.ConversationChannel;
import com.openframe.api.dto.ticket.conversation.ConversationEntry;
import com.openframe.api.dto.ticket.conversation.ConversationEntryType;
import com.openframe.api.dto.ticket.conversation.ConversationPosition;
import com.openframe.api.dto.ticket.conversation.ConversationSlice;
import com.openframe.api.exception.ticket.TicketNotFoundException;
import com.openframe.api.service.ticket.spi.TicketConversationSource;
import com.openframe.core.exception.BadRequestException;
import com.openframe.data.document.ticket.Ticket;
import com.openframe.data.document.ticket.TicketNote;
import com.openframe.data.document.user.User;
import com.openframe.data.repository.ticket.TicketNoteRepository;
import com.openframe.data.repository.user.UserRepository;
import com.openframe.external.dto.ticket.TicketConversationResponse;
import com.openframe.external.util.ExternalCursors;
import com.openframe.security.authentication.AuthPrincipal;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.data.domain.Limit;
import org.springframework.data.domain.Sort;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.same;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class TicketConversationServiceTest {

    private static final String TICKET_ID = "6750a1b2c3d4e5f601234567";
    private static final String TECH_ID = "user-7";
    private static final Instant T1 = Instant.parse("2026-12-01T10:00:00Z");
    private static final Instant T2 = Instant.parse("2026-12-01T10:05:00Z");
    private static final Instant T3 = Instant.parse("2026-12-01T10:10:00Z");
    private static final Instant T4 = Instant.parse("2026-12-01T10:15:00Z");

    @Mock private TicketReadService ticketReadService;
    @Mock private TicketNoteRepository ticketNoteRepository;
    @Mock private UserRepository userRepository;

    private final AuthPrincipal principal = AuthPrincipal.builder().id("owner-1").build();
    private final List<ConversationEntry> messages = new ArrayList<>();
    private final List<TicketNote> notes = new ArrayList<>();
    // Set to make the source stop reading there, as a long run of skipped messages does.
    private ConversationPosition sourceStopsAt;
    private final TicketConversationSource source = (ticketId, after, limit) -> {
        boolean stops = sourceStopsAt != null && (after == null || after.compareTo(sourceStopsAt) < 0);
        List<ConversationEntry> entries = messages.stream()
                .filter(entry -> TICKET_ID.equals(ticketId))
                .sorted(Comparator.comparing(ConversationEntry::position))
                .filter(entry -> after == null || entry.position().compareTo(after) > 0)
                .filter(entry -> !stops || entry.position().compareTo(sourceStopsAt) <= 0)
                .limit(limit)
                .toList();
        return stops ? new ConversationSlice(entries, sourceStopsAt) : ConversationSlice.complete(entries);
    };

    private TicketConversationService service;

    @BeforeEach
    void setUp() {
        when(ticketReadService.requireTicket(same(principal), eq(TICKET_ID))).thenReturn(Ticket.builder().id(TICKET_ID).build());
        when(ticketNoteRepository.findByTicketId(eq(TICKET_ID), any(Sort.class), any(Limit.class)))
                .thenAnswer(call -> notesAfter(null, call.getArgument(2)));
        when(ticketNoteRepository.findByTicketIdAfter(eq(TICKET_ID), any(Instant.class), any(String.class), any(Sort.class), any(Limit.class)))
                .thenAnswer(call -> notesAfter(new ConversationPosition(call.getArgument(1), call.getArgument(2)), call.getArgument(4)));
        when(userRepository.findAllById(any())).thenReturn(List.of());
        service = new TicketConversationService(ticketReadService, ticketNoteRepository, userRepository, Optional.of(source));
    }

    @Test
    void getConversation_messagesAndNotes_mergedOldestFirst() {
        // setup
        messages.add(message("m1", T1));
        messages.add(message("m3", T3));
        givenNotes(note("n2", T2), note("n4", T4));

        // execution
        TicketConversationResponse page = service.getConversation(principal, TICKET_ID, null, 50);

        // verifications
        assertThat(page.items()).extracting(ConversationEntry::id).containsExactly("m1", "n2", "m3", "n4");
        assertThat(page.items()).extracting(ConversationEntry::type).containsExactly(
                ConversationEntryType.MESSAGE, ConversationEntryType.NOTE, ConversationEntryType.MESSAGE, ConversationEntryType.NOTE);
    }

    @Test
    void getConversation_walkingPagesWithEqualTimestamps_everyEntryOnceInOrder() {
        // setup
        messages.add(message("b", T1));
        messages.add(message("d", T2));
        messages.add(message("a", T1));
        givenNotes(note("c", T1), note("e", T2));
        List<String> seen = new ArrayList<>();
        String cursor = null;

        // execution
        TicketConversationResponse page;
        do {
            page = service.getConversation(principal, TICKET_ID, cursor, 2);
            page.items().forEach(entry -> seen.add(entry.id()));
            cursor = page.pageInfo().getEndCursor();
        } while (page.pageInfo().isHasNextPage());

        // verifications
        assertThat(seen).containsExactly("a", "b", "c", "d", "e");
    }

    @Test
    void getConversation_morePagesLeft_hasNextPageAndEndCursorOfLastItem() {
        // setup
        messages.add(message("m1", T1));
        messages.add(message("m2", T2));
        givenNotes(note("n3", T3));

        // execution
        TicketConversationResponse first = service.getConversation(principal, TICKET_ID, null, 2);
        TicketConversationResponse last = service.getConversation(principal, TICKET_ID, first.pageInfo().getEndCursor(), 2);

        // verifications
        assertThat(first.items()).extracting(ConversationEntry::id).containsExactly("m1", "m2");
        assertThat(first.pageInfo().isHasNextPage()).isTrue();
        assertThat(first.pageInfo().getEndCursor()).isNotBlank();
        assertThat(last.items()).extracting(ConversationEntry::id).containsExactly("n3");
        assertThat(last.pageInfo().isHasNextPage()).isFalse();
    }

    @Test
    void getConversation_emptyConversation_noItemsNoNextPage() {
        // execution
        TicketConversationResponse page = service.getConversation(principal, TICKET_ID, null, 50);

        // verifications
        assertThat(page.items()).isEmpty();
        assertThat(page.pageInfo().isHasNextPage()).isFalse();
    }

    @Test
    void getConversation_note_mappedAsTechnicianNoteWithNameAndUpdatedAt() {
        // setup
        TicketNote note = note("n1", T1);
        note.setUpdatedAt(T3);
        givenNotes(note);
        when(userRepository.findAllById(any())).thenReturn(List.of(user(TECH_ID, "Ada", "Lovelace")));

        // execution
        ConversationEntry entry = service.getConversation(principal, TICKET_ID, null, 50).items().getFirst();

        // verifications
        assertThat(entry.type()).isEqualTo(ConversationEntryType.NOTE);
        assertThat(entry.channel()).isNull();
        assertThat(entry.text()).isEqualTo("note n1");
        assertThat(entry.createdAt()).isEqualTo(T1);
        assertThat(entry.updatedAt()).isEqualTo(T3);
        assertThat(entry.author()).isEqualTo(new ConversationAuthor(ConversationAuthorRole.TECHNICIAN, TECH_ID, "Ada Lovelace"));
    }

    @Test
    void getConversation_technicianMessageWithoutName_nameFilledFromUser() {
        // setup
        messages.add(entry("m1", T1, new ConversationAuthor(ConversationAuthorRole.TECHNICIAN, TECH_ID, null)));
        when(userRepository.findAllById(any())).thenReturn(List.of(user(TECH_ID, "Ada", "Lovelace")));

        // execution
        ConversationEntry entry = service.getConversation(principal, TICKET_ID, null, 50).items().getFirst();

        // verifications
        assertThat(entry.author().name()).isEqualTo("Ada Lovelace");
    }

    @Test
    void getConversation_unknownTechnician_nameStaysNull() {
        // setup
        givenNotes(note("n1", T1));

        // execution
        ConversationEntry entry = service.getConversation(principal, TICKET_ID, null, 50).items().getFirst();

        // verifications
        assertThat(entry.author()).isEqualTo(new ConversationAuthor(ConversationAuthorRole.TECHNICIAN, TECH_ID, null));
    }

    @Test
    void getConversation_clientMessage_authorKeptAsSourceGaveIt() {
        // setup
        ConversationAuthor client = new ConversationAuthor(ConversationAuthorRole.CLIENT, "machine-1", null);
        messages.add(entry("m1", T1, client));

        // execution
        ConversationEntry entry = service.getConversation(principal, TICKET_ID, null, 50).items().getFirst();

        // verifications
        assertThat(entry.author()).isEqualTo(client);
    }

    @Test
    void getConversation_noConversationSource_notesOnly() {
        // setup
        service = new TicketConversationService(ticketReadService, ticketNoteRepository, userRepository, Optional.empty());
        givenNotes(note("n1", T1), note("n2", T2));

        // execution
        TicketConversationResponse page = service.getConversation(principal, TICKET_ID, null, 50);

        // verifications
        assertThat(page.items()).extracting(ConversationEntry::id).containsExactly("n1", "n2");
    }

    @Test
    void getConversation_limitSmallerThanConversation_pageCut() {
        // setup
        messages.add(message("m1", T1));
        givenNotes(note("n2", T2));

        // execution
        TicketConversationResponse page = service.getConversation(principal, TICKET_ID, null, 1);

        // verifications
        assertThat(page.items()).extracting(ConversationEntry::id).containsExactly("m1");
        assertThat(page.pageInfo().isHasNextPage()).isTrue();
    }

    @Test
    void getConversation_unreadableCursor_badRequest() {
        assertThatThrownBy(() -> service.getConversation(principal, TICKET_ID, "not-a-cursor", 50))
                .isInstanceOf(BadRequestException.class);
    }

    @Test
    void getConversation_unknownTicket_notFoundAndNothingRead() {
        // setup
        when(ticketReadService.requireTicket(same(principal), eq("missing"))).thenThrow(new TicketNotFoundException("missing"));

        // execution / verifications
        assertThatThrownBy(() -> service.getConversation(principal, "missing", null, 50))
                .isInstanceOf(TicketNotFoundException.class);
    }

    private void givenNotes(TicketNote... given) {
        notes.addAll(List.of(given));
    }

    private List<TicketNote> notesAfter(ConversationPosition after, Limit limit) {
        return notes.stream()
                .sorted(Comparator.comparing(TicketNote::getCreatedAt).thenComparing(TicketNote::getId))
                .filter(note -> after == null || new ConversationPosition(note.getCreatedAt(), note.getId()).compareTo(after) > 0)
                .limit(limit.max())
                .toList();
    }

    private static ConversationEntry message(String id, Instant createdAt) {
        return entry(id, createdAt, new ConversationAuthor(ConversationAuthorRole.AI, null, "Fae"));
    }

    private static ConversationEntry entry(String id, Instant createdAt, ConversationAuthor author) {
        return new ConversationEntry(id, ConversationEntryType.MESSAGE, ConversationChannel.CHAT, author,
                "message " + id, createdAt, null, null, List.of());
    }

    private static TicketNote note(String id, Instant createdAt) {
        return TicketNote.builder().id(id).ticketId(TICKET_ID).content("note " + id).authorId(TECH_ID)
                .createdAt(createdAt).build();
    }

    private static User user(String id, String firstName, String lastName) {
        User user = new User();
        user.setId(id);
        user.setFirstName(firstName);
        user.setLastName(lastName);
        return user;
    }

    @Test
    void getConversation_firstAndNextPage_hasPreviousPageOnlyAfterACursor() {
        // setup
        messages.add(message("m1", T1));
        messages.add(message("m2", T2));

        // execution
        TicketConversationResponse first = service.getConversation(principal, TICKET_ID, null, 1);
        TicketConversationResponse next = service.getConversation(principal, TICKET_ID, first.pageInfo().getEndCursor(), 1);

        // verifications
        assertThat(first.pageInfo().isHasPreviousPage()).isFalse();
        assertThat(next.pageInfo().isHasPreviousPage()).isTrue();
    }

    @Test
    void getConversation_pageEndingOnANote_noteNotRepeatedOnTheNextPage() {
        // setup
        messages.add(message("m1", T1));
        messages.add(message("m3", T3));
        givenNotes(note("n2", T2));

        // execution
        TicketConversationResponse first = service.getConversation(principal, TICKET_ID, null, 2);
        TicketConversationResponse next = service.getConversation(principal, TICKET_ID, first.pageInfo().getEndCursor(), 2);

        // verifications
        assertThat(first.items()).extracting(ConversationEntry::id).containsExactly("m1", "n2");
        assertThat(next.items()).extracting(ConversationEntry::id).containsExactly("m3");
    }

    @Test
    void getConversation_technicianWithoutAnyName_nameStaysNull() {
        // setup
        givenNotes(note("n1", T1));
        when(userRepository.findAllById(any())).thenReturn(List.of(user(TECH_ID, " ", null)));

        // execution
        ConversationEntry entry = service.getConversation(principal, TICKET_ID, null, 50).items().getFirst();

        // verifications
        assertThat(entry.author().name()).isNull();
    }

    @Test
    void getConversation_technicianWithLastNameOnly_lastNameUsed() {
        // setup
        givenNotes(note("n1", T1));
        when(userRepository.findAllById(any())).thenReturn(List.of(user(TECH_ID, null, "Lovelace")));

        // execution
        ConversationEntry entry = service.getConversation(principal, TICKET_ID, null, 50).items().getFirst();

        // verifications
        assertThat(entry.author().name()).isEqualTo("Lovelace");
    }

    @Test
    void getConversation_namedOrNonTechnicianAuthors_notRenamed() {
        // setup
        ConversationAuthor named = new ConversationAuthor(ConversationAuthorRole.TECHNICIAN, TECH_ID, "Grace");
        ConversationAuthor client = new ConversationAuthor(ConversationAuthorRole.CLIENT, TECH_ID, null);
        messages.add(entry("m1", T1, named));
        messages.add(entry("m2", T2, client));
        givenNotes(note("n3", T3));
        when(userRepository.findAllById(any())).thenReturn(List.of(user(TECH_ID, "Ada", "Lovelace")));

        // execution
        List<ConversationEntry> items = service.getConversation(principal, TICKET_ID, null, 50).items();

        // verifications
        assertThat(items).extracting(ConversationEntry::author).containsExactly(named, client,
                new ConversationAuthor(ConversationAuthorRole.TECHNICIAN, TECH_ID, "Ada Lovelace"));
    }

    @Test
    void getConversation_exactlyLimitEntries_noNextPage() {
        // setup
        messages.add(message("m1", T1));
        givenNotes(note("n2", T2));

        // execution
        TicketConversationResponse page = service.getConversation(principal, TICKET_ID, null, 2);

        // verifications
        assertThat(page.items()).hasSize(2);
        assertThat(page.pageInfo().isHasNextPage()).isFalse();
    }

    @Test
    void getConversation_sourceStoppedReading_pageEndsWhereItStoppedAndWalkGoesOn() {
        // setup
        messages.add(message("m1", T1));
        messages.add(message("m4", T4));
        givenNotes(note("n3", T3));
        sourceStopsAt = new ConversationPosition(T2, "x");

        // execution
        TicketConversationResponse first = service.getConversation(principal, TICKET_ID, null, 10);
        TicketConversationResponse next = service.getConversation(principal, TICKET_ID, first.pageInfo().getEndCursor(), 10);

        // verifications
        assertThat(first.items()).extracting(ConversationEntry::id).containsExactly("m1");
        assertThat(first.pageInfo().isHasNextPage()).isTrue();
        assertThat(first.pageInfo().getEndCursor()).isEqualTo(ExternalCursors.encodeConversation(sourceStopsAt));
        assertThat(next.items()).extracting(ConversationEntry::id).containsExactly("n3", "m4");
        assertThat(next.pageInfo().isHasNextPage()).isFalse();
    }

    @Test
    void getConversation_sourceStoppedWithNothingFound_emptyPageWithNextCursor() {
        // setup
        messages.add(message("m4", T4));
        sourceStopsAt = new ConversationPosition(T2, "x");

        // execution
        TicketConversationResponse page = service.getConversation(principal, TICKET_ID, null, 10);

        // verifications
        assertThat(page.items()).isEmpty();
        assertThat(page.pageInfo().isHasNextPage()).isTrue();
        assertThat(page.pageInfo().getStartCursor()).isNull();
        assertThat(page.pageInfo().getEndCursor()).isEqualTo(ExternalCursors.encodeConversation(sourceStopsAt));
    }

    @Test
    void getConversation_afterACursor_notesReadFromItWithOneExtra() {
        // setup
        String cursor = ExternalCursors.encodeConversation(new ConversationPosition(T2, "m2"));

        // execution
        service.getConversation(principal, TICKET_ID, cursor, 5);

        // verifications
        verify(ticketNoteRepository).findByTicketIdAfter(eq(TICKET_ID), eq(T2), eq("m2"), any(Sort.class), eq(Limit.of(6)));
        verify(ticketNoteRepository, never()).findByTicketId(TICKET_ID);
    }

    @Test
    void getConversation_firstPage_notesReadWithOneExtra() {
        // execution
        service.getConversation(principal, TICKET_ID, null, 5);

        // verifications
        verify(ticketNoteRepository).findByTicketId(eq(TICKET_ID), any(Sort.class), eq(Limit.of(6)));
        verify(ticketNoteRepository, never()).findByTicketId(TICKET_ID);
    }
}
