package com.openframe.notification.readstate;

import com.openframe.data.document.notification.Notification;
import com.openframe.data.document.notification.NotificationCategory;
import com.openframe.data.document.notification.NotificationEntityType;
import com.openframe.data.document.notification.NotificationReadState;
import com.openframe.data.document.notification.NotificationSeverity;
import com.openframe.data.document.notification.ReadStatus;
import com.openframe.data.document.notification.RecipientType;
import com.openframe.data.repository.notification.NotificationReadStateRepository;
import com.openframe.data.service.TenantIdProvider;
import org.junit.jupiter.api.BeforeEach;
import org.mockito.ArgumentCaptor;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class NotificationReadStateServiceTest {

    private static final String ALICE = "user-alice";
    private static final RecipientType U = RecipientType.USER;

    private NotificationReadStateRepository repository;
    private RecordingListener listener;
    private NotificationReadStateService service;

    @BeforeEach
    void setUp() {
        repository = mock(NotificationReadStateRepository.class);
        listener = new RecordingListener();
        service = service(List.of(listener));
    }

    private NotificationReadStateService service(List<NotificationReadEventListener> listeners) {
        return new NotificationReadStateService(repository, mock(TenantIdProvider.class), listeners,
                new NotificationReadStateMapperImpl());
    }

    @Test
    @DisplayName("Given a persisted notification, when rows are created for its audience, then every row carries its type and severity so the list can be narrowed without a join")
    void create_for_audience_copies_type_and_severity_onto_every_row() {
        Notification notification = Notification.builder()
                .id("n-1")
                .category(NotificationCategory.MINGO)
                .title("Approval needed")
                .type("MINGO_APPROVAL_REQUEST")
                .severity(NotificationSeverity.WARNING)
                .build();

        service.createForAudience(notification, null, U, List.of(ALICE, "user-bob"));

        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<NotificationReadState>> rows = ArgumentCaptor.forClass(List.class);
        verify(repository).bulkInsertUnordered(rows.capture());
        assertThat(rows.getValue())
                .extracting(NotificationReadState::getRecipientId, NotificationReadState::getType,
                        NotificationReadState::getSeverity, NotificationReadState::getCategory, NotificationReadState::getStatus)
                .containsExactly(
                        tuple(ALICE, "MINGO_APPROVAL_REQUEST", NotificationSeverity.WARNING, NotificationCategory.MINGO, ReadStatus.UNREAD),
                        tuple("user-bob", "MINGO_APPROVAL_REQUEST", NotificationSeverity.WARNING, NotificationCategory.MINGO, ReadStatus.UNREAD));
    }

    @Test
    @DisplayName("Given a notification about customers B and A, when rows are created for its audience, then every row names both, so a person who loses them no longer sees it; one about no customer names none")
    void create_for_audience_stores_the_customers_on_every_row() {
        Notification notification = Notification.builder().id("n-1").category(NotificationCategory.TICKETS).build();

        service.createForAudience(notification, null, U, List.of(ALICE, "user-bob"), Set.of("org-b", "org-a"));
        service.createForAudienceInTransaction(notification, null, U, List.of(ALICE), Set.of());

        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<NotificationReadState>> rows = ArgumentCaptor.forClass(List.class);
        verify(repository).bulkInsertUnordered(rows.capture());
        assertThat(rows.getValue()).extracting(NotificationReadState::getOrganizationIds)
                .containsExactly(List.of("org-a", "org-b"), List.of("org-a", "org-b"));
        verify(repository).insert(rows.capture());
        assertThat(rows.getValue()).extracting(NotificationReadState::getOrganizationIds).containsOnlyNulls();
    }

    @Test
    void createForAudienceWithoutNotificationLeavesTypeAndSeverityUnset() {
        service.createForAudience("n-1", NotificationCategory.MINGO, "Approval needed", U, List.of(ALICE));

        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<NotificationReadState>> rows = ArgumentCaptor.forClass(List.class);
        verify(repository).bulkInsertUnordered(rows.capture());
        assertThat(rows.getValue()).singleElement().satisfies(row -> {
            assertThat(row.getNotificationId()).isEqualTo("n-1");
            assertThat(row.getCategory()).isEqualTo(NotificationCategory.MINGO);
            assertThat(row.getTitle()).isEqualTo("Approval needed");
            assertThat(row.getType()).isNull();
            assertThat(row.getSeverity()).isNull();
        });
    }

    @Test
    @DisplayName("Given an UNREAD row, when markRead flips it, then every listener gets ONE event carrying the id and the READ transition")
    void mark_read_publishes_a_read_event() {
        when(repository.markAsRead(ALICE, U, "n-1", List.of(ReadStatus.UNREAD, ReadStatus.ARCHIVED))).thenReturn(1L);

        assertThat(service.markRead(ALICE, U, "n-1")).isTrue();

        assertThat(listener.events).hasSize(1);
        NotificationReadEvent event = listener.events.get(0);
        assertThat(event.recipientId()).isEqualTo(ALICE);
        assertThat(event.recipientType()).isEqualTo(U);
        assertThat(event.notificationIds()).containsExactly("n-1");
        assertThat(event.transition()).isEqualTo(NotificationReadEvent.Transition.READ);
    }

    @Test
    @DisplayName("Given an already-read row, when markRead matches nothing, then NO event fires — repeats and races must not re-trigger retractions")
    void idempotent_mark_read_stays_silent() {
        when(repository.markAsRead(ALICE, U, "n-1", List.of(ReadStatus.UNREAD, ReadStatus.ARCHIVED))).thenReturn(0L);

        assertThat(service.markRead(ALICE, U, "n-1")).isFalse();

        assertThat(listener.events).isEmpty();
    }

    @Test
    @DisplayName("Given several UNREAD rows, when markAllAsRead flips them, then their ids ride in ONE bulk event, snapshot taken before the flip")
    void mark_all_as_read_publishes_one_bulk_event() {
        when(repository.findByRecipientIdAndRecipientTypeAndStatusIn(ALICE, U, List.of(ReadStatus.UNREAD, ReadStatus.ARCHIVED)))
                .thenReturn(List.of(row(ALICE, U, "n-1", ReadStatus.UNREAD), row(ALICE, U, "n-2", ReadStatus.UNREAD)));
        when(repository.markAsReadByIds(any(), eq(ALICE), eq(U), anyCollection(), eq(List.of(ReadStatus.UNREAD, ReadStatus.ARCHIVED)))).thenReturn(2L);

        assertThat(service.markAllAsRead(ALICE, U)).isEqualTo(2L);

        assertThat(listener.events).hasSize(1);
        assertThat(listener.events.get(0).notificationIds()).containsExactly("n-1", "n-2");
        assertThat(listener.events.get(0).transition()).isEqualTo(NotificationReadEvent.Transition.READ);
    }

    @Test
    @DisplayName("Given nothing unread, when markAllAsRead runs, then no event fires")
    void mark_all_as_read_with_nothing_unread_stays_silent() {
        when(repository.findByRecipientIdAndRecipientTypeAndStatusIn(ALICE, U, List.of(ReadStatus.UNREAD, ReadStatus.ARCHIVED)))
                .thenReturn(List.of());

        assertThat(service.markAllAsRead(ALICE, U)).isZero();

        assertThat(listener.events).isEmpty();
    }

    @Test
    @DisplayName("Given an UNREAD and an ARCHIVED row, when markAllAsRead runs, then both ride in the bulk event — an archived row turns read on interaction like an unread one")
    void mark_all_as_read_flips_archived_rows_too() {
        when(repository.findByRecipientIdAndRecipientTypeAndStatusIn(ALICE, U, List.of(ReadStatus.UNREAD, ReadStatus.ARCHIVED)))
                .thenReturn(List.of(row(ALICE, U, "n-1", ReadStatus.UNREAD), row(ALICE, U, "n-2", ReadStatus.ARCHIVED)));
        when(repository.markAsReadByIds(any(), eq(ALICE), eq(U), anyCollection(), eq(List.of(ReadStatus.UNREAD, ReadStatus.ARCHIVED)))).thenReturn(2L);

        assertThat(service.markAllAsRead(ALICE, U)).isEqualTo(2L);

        assertThat(listener.events.get(0).notificationIds()).containsExactly("n-1", "n-2");
    }

    @Test
    @DisplayName("Given a live row, when deleteNotification soft-deletes it, then the event carries the DELETED transition")
    void delete_publishes_a_deleted_event() {
        when(repository.softDelete(ALICE, U, "n-1")).thenReturn(1L);

        assertThat(service.deleteNotification(ALICE, U, "n-1")).isTrue();

        assertThat(listener.events).hasSize(1);
        assertThat(listener.events.get(0).transition()).isEqualTo(NotificationReadEvent.Transition.DELETED);
        assertThat(listener.events.get(0).notificationIds()).containsExactly("n-1");
    }

    @Test
    @DisplayName("Given READ rows, when deleteAllRead sweeps them, then their ids ride in one DELETED event")
    void delete_all_read_publishes_one_bulk_event() {
        when(repository.findByRecipientIdAndRecipientTypeAndStatus(ALICE, U, ReadStatus.READ))
                .thenReturn(List.of(row(ALICE, U, "n-3", ReadStatus.READ)));
        when(repository.softDeleteByIds(any(), eq(ALICE), eq(U), anyCollection())).thenReturn(1L);

        assertThat(service.deleteAllRead(ALICE, U)).isEqualTo(1L);

        assertThat(listener.events).hasSize(1);
        assertThat(listener.events.get(0).notificationIds()).containsExactly("n-3");
        assertThat(listener.events.get(0).transition()).isEqualTo(NotificationReadEvent.Transition.DELETED);
    }

    @Test
    @DisplayName("Given mixed recipient rows, when dismissForAllRecipients resolves the notification, then only the previously-UNREAD recipients get an event, each their own")
    void dismiss_for_all_publishes_per_unread_recipient() {
        when(repository.findByNotificationId("n-1")).thenReturn(List.of(
                row(ALICE, U, "n-1", ReadStatus.UNREAD),
                row("user-bob", U, "n-1", ReadStatus.READ),
                row("machine-1", RecipientType.MACHINE, "n-1", ReadStatus.UNREAD)));
        when(repository.markAllRecipientsRead("n-1")).thenReturn(2L);

        assertThat(service.dismissForAllRecipients("n-1")).isEqualTo(2L);

        assertThat(listener.events).hasSize(2);
        assertThat(listener.events).extracting(NotificationReadEvent::recipientId)
                .containsExactly(ALICE, "machine-1");
        assertThat(listener.events).allSatisfy(event -> {
            assertThat(event.notificationIds()).containsExactly("n-1");
            assertThat(event.transition()).isEqualTo(NotificationReadEvent.Transition.READ);
        });
    }

    @Test
    @DisplayName("Given two notifications about one ticket unread for a user and a machine, when archiveEntityForAllRecipients runs, then both rows are archived and each recipient gets an ARCHIVED event")
    void archive_entity_for_all_recipients_publishes_per_unread_row() {
        when(repository.findUnreadByEntity(NotificationEntityType.TICKET, "ticket-1", null)).thenReturn(List.of(
                row(ALICE, U, "n-1", ReadStatus.UNREAD),
                row("machine-1", RecipientType.MACHINE, "n-2", ReadStatus.UNREAD)));
        when(repository.archiveUnreadByEntity(NotificationEntityType.TICKET, "ticket-1", null)).thenReturn(2L);

        assertThat(service.archiveEntityForAllRecipients(NotificationEntityType.TICKET, "ticket-1")).isEqualTo(2L);

        assertThat(listener.events).extracting(NotificationReadEvent::recipientId)
                .containsExactly(ALICE, "machine-1");
        assertThat(listener.events).extracting(NotificationReadEvent::transition)
                .containsOnly(NotificationReadEvent.Transition.ARCHIVED);
    }

    @Test
    @DisplayName("Given nothing unread about the ticket, when archiveEntityForAllRecipients runs, then nothing is archived and no event fires")
    void archive_entity_for_all_recipients_with_nothing_unread_stays_silent() {
        when(repository.findUnreadByEntity(NotificationEntityType.TICKET, "ticket-1", null)).thenReturn(List.of());

        assertThat(service.archiveEntityForAllRecipients(NotificationEntityType.TICKET, "ticket-1")).isZero();

        assertThat(listener.events).isEmpty();
    }

    @Test
    @DisplayName("Given two notifications about one insight unread for a user and a machine, when markEntitiesAsReadForAllRecipients runs, then exactly the rows read before flip and each recipient gets one READ event with all their notifications")
    void mark_entities_as_read_for_all_recipients_flips_the_snapshot_and_publishes_per_recipient() {
        when(repository.findUnreadByEntities(NotificationEntityType.INSIGHT, List.of("insight-1"), null)).thenReturn(List.of(
                unreadRow("row-1", ALICE, U, "n-1"),
                unreadRow("row-2", "machine-1", RecipientType.MACHINE, "n-1"),
                unreadRow("row-3", ALICE, U, "n-2")));
        when(repository.markRowsAsRead(null, List.of("row-1", "row-2", "row-3"))).thenReturn(3L);

        assertThat(service.markEntitiesAsReadForAllRecipients(NotificationEntityType.INSIGHT, List.of("insight-1"))).isEqualTo(3L);

        assertThat(listener.events).containsExactlyInAnyOrder(
                new NotificationReadEvent(ALICE, U, List.of("n-1", "n-2"), NotificationReadEvent.Transition.READ),
                new NotificationReadEvent("machine-1", RecipientType.MACHINE, List.of("n-1"), NotificationReadEvent.Transition.READ));
    }

    @Test
    @DisplayName("Given nothing unread about the insight, when markEntitiesAsReadForAllRecipients runs, then nothing is flipped and no event fires")
    void mark_entities_as_read_for_all_recipients_with_nothing_unread_stays_silent() {
        when(repository.findUnreadByEntities(NotificationEntityType.INSIGHT, List.of("insight-1"), null)).thenReturn(List.of());

        assertThat(service.markEntitiesAsReadForAllRecipients(NotificationEntityType.INSIGHT, List.of("insight-1"))).isZero();

        verify(repository, never()).markRowsAsRead(any(), anyCollection());
        assertThat(listener.events).isEmpty();
    }

    @Test
    @DisplayName("Given a listener that throws, when an event fires, then the next listener still runs and the mutation result is untouched")
    void throwing_listener_neither_breaks_the_mutation_nor_its_neighbours() {
        RecordingListener survivor = new RecordingListener();
        service = service(List.of(event -> {
            throw new IllegalStateException("boom");
        }, survivor));
        when(repository.markAsRead(ALICE, U, "n-1", List.of(ReadStatus.UNREAD, ReadStatus.ARCHIVED))).thenReturn(1L);

        assertThat(service.markRead(ALICE, U, "n-1")).isTrue();

        assertThat(survivor.events).hasSize(1);
    }

    private static NotificationReadState unreadRow(String id, String recipientId, RecipientType type, String notificationId) {
        NotificationReadState row = row(recipientId, type, notificationId, ReadStatus.UNREAD);
        row.setId(id);
        return row;
    }

    private static NotificationReadState row(String recipientId, RecipientType type, String notificationId, ReadStatus status) {
        return NotificationReadState.builder()
                .recipientId(recipientId)
                .recipientType(type)
                .notificationId(notificationId)
                .status(status)
                .build();
    }

    private static final class RecordingListener implements NotificationReadEventListener {
        private final List<NotificationReadEvent> events = new ArrayList<>();

        @Override
        public void onReadStateChanged(NotificationReadEvent event) {
            events.add(event);
        }
    }
}
