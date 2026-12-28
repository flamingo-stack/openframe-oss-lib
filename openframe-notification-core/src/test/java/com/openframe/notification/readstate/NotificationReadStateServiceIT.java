package com.openframe.notification.readstate;

import com.openframe.data.document.notification.Notification;
import com.openframe.data.document.notification.NotificationCategory;
import com.openframe.data.document.notification.NotificationEntityType;
import com.openframe.data.document.notification.NotificationReadState;
import com.openframe.data.document.notification.ReadStatus;
import com.openframe.data.document.notification.RecipientType;
import com.openframe.notification.spec.NotificationEntityRef;
import com.openframe.notification.support.BaseMongoIntegrationTest;
import com.openframe.notification.support.ReadStateIntegrationTestApplication;
import jakarta.validation.ConstraintViolationException;
import org.bson.Document;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.entry;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.springframework.data.mongodb.core.query.Criteria.where;
import static org.springframework.data.mongodb.core.query.Query.query;
import org.springframework.data.mongodb.core.query.Update;

@SpringBootTest(classes = ReadStateIntegrationTestApplication.class,
        properties = "openframe.tenant-isolation.enabled=true")
@Tag("integration")
@EnabledIfSystemProperty(named = "integration.tests", matches = "true")
class NotificationReadStateServiceIT extends BaseMongoIntegrationTest {

    private static final String ALICE = "user-alice";
    private static final String BOB = "user-bob";
    private static final String MACHINE_1 = "machine-1";
    private static final RecipientType U = RecipientType.USER;
    private static final RecipientType M = RecipientType.MACHINE;
    private static final NotificationCategory CAT_TICKETS = NotificationCategory.TICKETS;
    private static final NotificationCategory CAT_MINGO = NotificationCategory.MINGO;

    @Autowired
    private NotificationReadStateService service;

    @Autowired
    private MongoTemplate mongoTemplate;

    @MockitoBean
    private NotificationReadEventListener readEventListener;

    @BeforeEach
    void resetCollections() {
        mongoTemplate.dropCollection(Notification.class);
        mongoTemplate.dropCollection(NotificationReadState.class);
    }

    @Test
    @DisplayName("Claimed deliveries count as unread only while the recipient can see a named customer")
    void claimedRecipients_respectCustomerAccess() {
        Notification notification = Notification.builder().id("notif-1").category(CAT_MINGO).build();
        Set<String> customers = Set.of("customer-a", "customer-b");

        Set<String> claimed = service.insertNewUnreadRecipients(notification, null, U, Set.of(ALICE), customers);

        assertThat(claimed).containsExactly(ALICE);
        assertThat(service.hasUnread(ALICE, U, Set.of("customer-a"))).isTrue();
        assertThat(service.unreadCountsByCategory(ALICE, U, Set.of("customer-b"))).containsOnly(entry(CAT_MINGO, 1L));
        assertThat(service.hasUnread(ALICE, U, Set.of("customer-c"))).isFalse();
    }

    @Test
    @DisplayName("Given an eager-created UNREAD row, when markRead is called, then hasUnread flips from true to false for the recipient")
    void unread_to_read_round_trip() {
        service.createForAudience("notif-1", CAT_TICKETS, "title", U, Set.of(ALICE));
        assertThat(service.hasUnread(ALICE, U)).isTrue();
        assertThat(service.markRead(ALICE, U, "notif-1")).isTrue();
        assertThat(service.hasUnread(ALICE, U)).isFalse();
    }

    @Test
    @DisplayName("Given a blank/null recipientId or null recipientType, when hasUnread is called, then it throws ConstraintViolationException — invalid input is caller's bug, not a silent miss")
    void blank_input_throws() {
        assertThatThrownBy(() -> service.hasUnread(null, U)).isInstanceOf(ConstraintViolationException.class);
        assertThatThrownBy(() -> service.hasUnread("", U)).isInstanceOf(ConstraintViolationException.class);
        assertThatThrownBy(() -> service.hasUnread(ALICE, null)).isInstanceOf(ConstraintViolationException.class);
    }

    @Test
    @DisplayName("Given no read_state row for the caller, when markRead is called, then it returns false — caller is not in audience")
    void mark_read_no_audience() {
        assertThat(service.markRead(ALICE, U, "ghost")).isFalse();
    }

    @Test
    @DisplayName("Given two recipients sharing a notification, when one marks it read, then the other recipient's hasUnread stays true — markRead is per-recipient")
    void audience_isolation_by_id() {
        service.createForAudience("notif-1", CAT_TICKETS, "title", U, Set.of(ALICE, BOB));
        service.markRead(ALICE, U, "notif-1");

        assertThat(service.hasUnread(ALICE, U)).isFalse();
        assertThat(service.hasUnread(BOB, U)).isTrue();
    }

    @Test
    @DisplayName("Given separate USER and MACHINE rows, when hasUnread is queried per recipientType, then each type sees only its own state — recipientType disambiguates")
    void audience_isolation_by_type() {
        service.createForAudience("notif-user", CAT_TICKETS, "title", U, Set.of(ALICE));
        service.createForAudience("notif-machine", CAT_TICKETS, "title", M, Set.of(MACHINE_1));

        assertThat(service.hasUnread(ALICE, U)).isTrue();
        assertThat(service.hasUnread(ALICE, M)).isFalse();
        assertThat(service.hasUnread(MACHINE_1, M)).isTrue();
        assertThat(service.hasUnread(MACHINE_1, U)).isFalse();
    }

    @Test
    @DisplayName("Given multiple UNREAD rows for the recipient, when markAllAsRead is called, then every row flips to READ in one bulk update and hasUnread becomes false")
    void mark_all_as_read() {
        service.createForAudience("n1", CAT_TICKETS, "title", U, Set.of(ALICE));
        service.createForAudience("n2", CAT_TICKETS, "title", U, Set.of(ALICE));

        assertThat(service.markAllAsRead(ALICE, U)).isEqualTo(2L);
        assertThat(service.hasUnread(ALICE, U)).isFalse();
    }

    @Test
    @DisplayName("Given a notification with UNREAD rows for several recipients, when dismissForAllRecipients is called, then every recipient's row flips to READ so it leaves the active list for all — used on lifecycle-resolve (e.g. an approval resolved by one admin)")
    void dismiss_for_all_recipients_marks_every_recipient_read() {
        service.createForAudience("notif-1", CAT_TICKETS, "title", U, Set.of(ALICE, BOB));
        assertThat(service.hasUnread(ALICE, U)).isTrue();
        assertThat(service.hasUnread(BOB, U)).isTrue();

        assertThat(service.dismissForAllRecipients("notif-1")).isEqualTo(2L);

        assertThat(service.hasUnread(ALICE, U)).isFalse();
        assertThat(service.hasUnread(BOB, U)).isFalse();
    }

    @Test
    @DisplayName("Given rows flipped to READ, when they are read back as entities, then readAt is a real Instant — regression: $$NOW must be a server/param timestamp, never the literal string '$$NOW' (which fails Instant conversion on read)")
    void read_at_is_a_real_instant_not_literal_now() {
        Instant before = Instant.now();
        service.createForAudience("notif-1", CAT_TICKETS, "title", U, Set.of(ALICE, BOB));
        service.dismissForAllRecipients("notif-1");

        // If readAt were persisted as the literal string "$$NOW", deserializing NotificationReadState
        // (Instant readAt) below would throw DateTimeParseException.
        List<NotificationReadState> rows = mongoTemplate.findAll(NotificationReadState.class);
        assertThat(rows).hasSize(2);
        assertThat(rows).allSatisfy(r -> {
            assertThat(r.getStatus()).isEqualTo(ReadStatus.READ);
            assertThat(r.getReadAt()).isNotNull().isInstanceOf(Instant.class);
            assertThat(r.getReadAt()).isAfterOrEqualTo(before.minusSeconds(5));
        });
    }

    @Test
    @DisplayName("Given one recipient who already deleted their row and one who left it UNREAD, when dismissForAllRecipients is called, then only the UNREAD row moves to READ — already-DELETED rows are left untouched")
    void dismiss_for_all_recipients_leaves_non_unread_untouched() {
        service.createForAudience("notif-1", CAT_TICKETS, "title", U, Set.of(ALICE, BOB));
        service.deleteNotification(BOB, U, "notif-1");

        assertThat(service.dismissForAllRecipients("notif-1")).isEqualTo(1L);

        NotificationReadState bobRow = mongoTemplate.findAll(NotificationReadState.class).stream()
                .filter(r -> r.getRecipientId().equals(BOB)).findFirst().orElseThrow();
        assertThat(bobRow.getStatus()).isEqualTo(ReadStatus.DELETED);
        assertThat(service.hasUnread(ALICE, U)).isFalse();
    }

    @Test
    @DisplayName("Given a blank/null notificationId, when dismissForAllRecipients is called, then it throws ConstraintViolationException — invalid input is caller's bug")
    void dismiss_for_all_recipients_blank_throws() {
        assertThatThrownBy(() -> service.dismissForAllRecipients(null)).isInstanceOf(ConstraintViolationException.class);
        assertThatThrownBy(() -> service.dismissForAllRecipients("")).isInstanceOf(ConstraintViolationException.class);
    }

    @Test
    @DisplayName("Given a read_state row for the caller, when deleteNotification is called, then the row is soft-deleted (status=DELETED) — Notification document and other recipients are untouched")
    void delete_notification_soft_deletes() {
        service.createForAudience("n1", CAT_TICKETS, "title", U, Set.of(ALICE));
        assertThat(service.deleteNotification(ALICE, U, "n1")).isTrue();

        NotificationReadState row = mongoTemplate.findAll(NotificationReadState.class).get(0);
        assertThat(row.getStatus()).isEqualTo(ReadStatus.DELETED);
    }

    @Test
    @DisplayName("Given a mix of UNREAD and READ rows for the recipient, when deleteAllRead is called, then only READ rows transition to DELETED — UNREAD rows remain visible and hasUnread stays true")
    void delete_all_read() {
        service.createForAudience("n1", CAT_TICKETS, "title", U, Set.of(ALICE));
        service.createForAudience("n2", CAT_TICKETS, "title", U, Set.of(ALICE));
        service.markRead(ALICE, U, "n1");

        assertThat(service.deleteAllRead(ALICE, U)).isEqualTo(1L);
        assertThat(service.hasUnread(ALICE, U)).isTrue();
    }

    @Test
    @DisplayName("Given UNREAD rows across multiple categories for the recipient, when unreadCountsByCategory is called, then a map of category → count is returned aggregating only that recipient's UNREAD rows")
    void unread_counts_by_category() {
        service.createForAudience("n1", CAT_TICKETS, "title", U, Set.of(ALICE));
        service.createForAudience("n2", CAT_TICKETS, "title", U, Set.of(ALICE));
        service.createForAudience("n3", CAT_MINGO, "title", U, Set.of(ALICE));

        Map<NotificationCategory, Long> counts = service.unreadCountsByCategory(ALICE, U);
        assertThat(counts).containsEntry(CAT_TICKETS, 2L).containsEntry(CAT_MINGO, 1L);
    }

    @Test
    @DisplayName("Given UNREAD rows on two tickets and a dialog, when unreadCountsByEntity is called for TICKET, then only the ticket ids come back, each with its own count, and the dialog is not in the map")
    void unread_counts_by_entity() {
        NotificationEntityRef ticketOne = NotificationEntityRef.of(NotificationEntityType.TICKET, "ticket-1").orElseThrow();
        NotificationEntityRef ticketTwo = NotificationEntityRef.of(NotificationEntityType.TICKET, "ticket-2").orElseThrow();
        NotificationEntityRef dialog = NotificationEntityRef.of(NotificationEntityType.DIALOG, "dialog-1").orElseThrow();
        service.createForAudience("n1", CAT_TICKETS, "title", ticketOne, U, Set.of(ALICE));
        service.createForAudience("n2", CAT_TICKETS, "title", ticketOne, U, Set.of(ALICE));
        service.createForAudience("n3", CAT_TICKETS, "title", ticketTwo, U, Set.of(ALICE));
        service.createForAudience("n4", CAT_MINGO, "title", dialog, U, Set.of(ALICE));

        Map<String, Long> counts = service.unreadCountsByEntity(ALICE, U, NotificationEntityType.TICKET);

        assertThat(counts).containsOnly(entry("ticket-1", 2L), entry("ticket-2", 1L));
    }

    @Test
    @DisplayName("Given rows carrying no entity at all, when unreadCountsByEntity is called, then they are skipped rather than grouped under a null id — a null bucket would break the non-null GraphQL contract")
    void unread_counts_by_entity_skips_rows_without_entity() {
        service.createForAudience("n1", CAT_TICKETS, "title", U, Set.of(ALICE));
        NotificationEntityRef ticket = NotificationEntityRef.of(NotificationEntityType.TICKET, "ticket-1").orElseThrow();
        service.createForAudience("n2", CAT_TICKETS, "title", ticket, U, Set.of(ALICE));

        Map<String, Long> counts = service.unreadCountsByEntity(ALICE, U, NotificationEntityType.TICKET);

        assertThat(counts).containsOnly(entry("ticket-1", 1L));
    }

    @Test
    @DisplayName("Given the same ticket unread for two recipients, when unreadCountsByEntity is called, then each recipient sees only their own row")
    void unread_counts_by_entity_are_per_recipient() {
        NotificationEntityRef ticket = NotificationEntityRef.of(NotificationEntityType.TICKET, "ticket-1").orElseThrow();
        service.createForAudience("n1", CAT_TICKETS, "title", ticket, U, Set.of(ALICE, BOB));
        service.markRead(BOB, U, "n1");

        assertThat(service.unreadCountsByEntity(ALICE, U, NotificationEntityType.TICKET))
                .containsOnly(entry("ticket-1", 1L));
        assertThat(service.unreadCountsByEntity(BOB, U, NotificationEntityType.TICKET)).isEmpty();
    }

    @Test
    @DisplayName("Given unread rows on two tickets, when markEntityAsRead is called for one, then only that ticket's rows flip and the other ticket keeps its count")
    void mark_entity_as_read_clears_one_entity_only() {
        NotificationEntityRef ticketOne = NotificationEntityRef.of(NotificationEntityType.TICKET, "ticket-1").orElseThrow();
        NotificationEntityRef ticketTwo = NotificationEntityRef.of(NotificationEntityType.TICKET, "ticket-2").orElseThrow();
        service.createForAudience("n1", CAT_TICKETS, "title", ticketOne, U, Set.of(ALICE));
        service.createForAudience("n2", CAT_TICKETS, "title", ticketOne, U, Set.of(ALICE));
        service.createForAudience("n3", CAT_TICKETS, "title", ticketTwo, U, Set.of(ALICE));

        long flipped = service.markEntityAsRead(ALICE, U, NotificationEntityType.TICKET, "ticket-1");

        assertThat(flipped).isEqualTo(2L);
        assertThat(service.unreadCountsByEntity(ALICE, U, NotificationEntityType.TICKET))
                .containsOnly(entry("ticket-2", 1L));
    }

    @Test
    @DisplayName("Given a row the recipient already deleted, when markEntityAsRead is called for that entity, then the deleted row stays deleted — a discarded card must not come back as read")
    void mark_entity_as_read_leaves_deleted_rows_alone() {
        NotificationEntityRef ticket = NotificationEntityRef.of(NotificationEntityType.TICKET, "ticket-1").orElseThrow();
        service.createForAudience("n1", CAT_TICKETS, "title", ticket, U, Set.of(ALICE));
        service.deleteNotification(ALICE, U, "n1");

        long flipped = service.markEntityAsRead(ALICE, U, NotificationEntityType.TICKET, "ticket-1");

        assertThat(flipped).isZero();
        List<NotificationReadState> rows = service.findRecipients("n1");
        assertThat(rows).singleElement().extracting(NotificationReadState::getStatus).isEqualTo(ReadStatus.DELETED);
    }

    @Test
    @DisplayName("Given an ARCHIVED row, when the recipient marks it read, then it flips to READ — interaction in history lands on read")
    void archived_row_turns_read_on_interaction() {
        service.createForAudience("n1", CAT_TICKETS, "title", U, Set.of(ALICE));
        archive("n1");
        assertThat(service.hasUnread(ALICE, U)).isFalse();

        assertThat(service.markRead(ALICE, U, "n1")).isTrue();

        assertThat(statusOf("n1")).isEqualTo(ReadStatus.READ);
    }

    @Test
    @DisplayName("Given an UNREAD and an ARCHIVED row, when markAllAsRead runs, then both end up READ")
    void mark_all_as_read_flips_archived_rows() {
        service.createForAudience("n1", CAT_TICKETS, "title", U, Set.of(ALICE));
        service.createForAudience("n2", CAT_TICKETS, "title", U, Set.of(ALICE));
        archive("n2");

        assertThat(service.markAllAsRead(ALICE, U)).isEqualTo(2L);

        assertThat(statusOf("n2")).isEqualTo(ReadStatus.READ);
    }

    @Test
    @DisplayName("Given a READ and an ARCHIVED row, when deleteAllRead sweeps, then only the read row goes — nobody has read the archived one yet")
    void delete_all_read_leaves_archived_rows() {
        service.createForAudience("n1", CAT_TICKETS, "title", U, Set.of(ALICE));
        service.createForAudience("n2", CAT_TICKETS, "title", U, Set.of(ALICE));
        service.markRead(ALICE, U, "n1");
        archive("n2");

        assertThat(service.deleteAllRead(ALICE, U)).isEqualTo(1L);

        assertThat(statusOf("n2")).isEqualTo(ReadStatus.ARCHIVED);
    }

    @Test
    @DisplayName("Given two notifications about one ticket unread for two users and a machine, plus another ticket, when archiveEntityForAllRecipients runs for the first ticket, then every row on it is ARCHIVED and the other ticket stays unread")
    void archive_entity_for_all_recipients_archives_every_row_on_the_entity() {
        NotificationEntityRef ticket = NotificationEntityRef.of(NotificationEntityType.TICKET, "ticket-1").orElseThrow();
        NotificationEntityRef other = NotificationEntityRef.of(NotificationEntityType.TICKET, "ticket-2").orElseThrow();
        service.createForAudience("n1", CAT_TICKETS, "title", ticket, U, Set.of(ALICE, BOB));
        service.createForAudience("n2", CAT_TICKETS, "title", ticket, M, Set.of(MACHINE_1));
        service.createForAudience("n3", CAT_TICKETS, "title", other, U, Set.of(ALICE));

        assertThat(service.archiveEntityForAllRecipients(NotificationEntityType.TICKET, "ticket-1")).isEqualTo(3L);

        assertThat(statusOf("n2")).isEqualTo(ReadStatus.ARCHIVED);
        assertThat(service.hasUnread(BOB, U)).isFalse();
        assertThat(service.unreadCountsByEntity(ALICE, U, NotificationEntityType.TICKET)).containsOnly(entry("ticket-2", 1L));
    }

    @Test
    @DisplayName("Given an insight's notifications unread for two users, read by one and archived for a machine, plus a second and a third insight and another tenant, when markEntitiesAsReadForAllRecipients runs for the first two, then only their UNREAD rows turn READ and each of the two users gets one event")
    void mark_entities_as_read_for_all_recipients_reads_only_unread_rows_on_the_entities() {
        NotificationEntityRef insight = NotificationEntityRef.of(NotificationEntityType.INSIGHT, "insight-1").orElseThrow();
        NotificationEntityRef second = NotificationEntityRef.of(NotificationEntityType.INSIGHT, "insight-2").orElseThrow();
        NotificationEntityRef other = NotificationEntityRef.of(NotificationEntityType.INSIGHT, "insight-3").orElseThrow();
        service.createForAudience("n1", CAT_TICKETS, "title", insight, U, Set.of(ALICE, BOB));
        service.createForAudience("n2", CAT_TICKETS, "title", insight, U, Set.of(ALICE));
        service.createForAudience("n3", CAT_TICKETS, "title", other, U, Set.of(ALICE));
        service.createForAudience("n4", CAT_TICKETS, "title", insight, M, Set.of(MACHINE_1));
        service.createForAudience("n6", CAT_TICKETS, "title", second, U, Set.of(BOB));
        archive("n4");
        service.markRead(ALICE, U, "n2");
        mongoTemplate.getCollection("notification_read_states").insertOne(new Document("tenantId", "another-tenant")
                .append("notificationId", "n5").append("entityType", "INSIGHT").append("entityId", "insight-1")
                .append("status", "UNREAD").append("recipientId", "user-other").append("recipientType", "USER"));
        clearInvocations(readEventListener);

        assertThat(service.markEntitiesAsReadForAllRecipients(NotificationEntityType.INSIGHT, Set.of("insight-1", "insight-2"))).isEqualTo(3L);

        assertThat(service.hasUnread(BOB, U)).isFalse();
        assertThat(statusOf("n4")).isEqualTo(ReadStatus.ARCHIVED);
        assertThat(mongoTemplate.getCollection("notification_read_states")
                .countDocuments(new Document("notificationId", "n5").append("status", "UNREAD"))).isEqualTo(1L);
        assertThat(service.unreadCountsByEntity(ALICE, U, NotificationEntityType.INSIGHT)).containsOnly(entry("insight-3", 1L));
        ArgumentCaptor<NotificationReadEvent> events = ArgumentCaptor.forClass(NotificationReadEvent.class);
        verify(readEventListener, times(2)).onReadStateChanged(events.capture());
        assertThat(events.getAllValues()).containsExactlyInAnyOrder(
                new NotificationReadEvent(ALICE, U, List.of("n1"), NotificationReadEvent.Transition.READ),
                new NotificationReadEvent(BOB, U, List.of("n1", "n6"), NotificationReadEvent.Transition.READ));
    }

    @Test
    @DisplayName("Given two insights unread for Alice and Bob, one of Alice's rows archived and one deleted, plus a third insight and another tenant, when markEntitiesAsRead runs for Alice and the first two, then only her rows on them turn READ and she gets one event")
    void mark_entities_as_read_reads_only_the_recipients_rows_on_the_entities() {
        NotificationEntityRef first = NotificationEntityRef.of(NotificationEntityType.INSIGHT, "insight-1").orElseThrow();
        NotificationEntityRef second = NotificationEntityRef.of(NotificationEntityType.INSIGHT, "insight-2").orElseThrow();
        NotificationEntityRef other = NotificationEntityRef.of(NotificationEntityType.INSIGHT, "insight-3").orElseThrow();
        service.createForAudience("n1", CAT_TICKETS, "title", first, U, Set.of(ALICE, BOB));
        service.createForAudience("n2", CAT_TICKETS, "title", second, U, Set.of(ALICE));
        service.createForAudience("n3", CAT_TICKETS, "title", second, U, Set.of(ALICE));
        service.createForAudience("n4", CAT_TICKETS, "title", first, U, Set.of(ALICE));
        service.createForAudience("n5", CAT_TICKETS, "title", other, U, Set.of(ALICE));
        archive("n3");
        service.deleteNotification(ALICE, U, "n4");
        mongoTemplate.getCollection("notification_read_states").insertOne(new Document("tenantId", "another-tenant")
                .append("notificationId", "n6").append("entityType", "INSIGHT").append("entityId", "insight-1")
                .append("status", "UNREAD").append("recipientId", ALICE).append("recipientType", "USER"));
        clearInvocations(readEventListener);

        long flipped = service.markEntitiesAsRead(ALICE, U, NotificationEntityType.INSIGHT, Set.of("insight-1", "insight-2"));

        assertThat(flipped).isEqualTo(3L);
        assertThat(statusOf("n2")).isEqualTo(ReadStatus.READ);
        assertThat(statusOf("n3")).isEqualTo(ReadStatus.READ);
        assertThat(statusOf("n4")).isEqualTo(ReadStatus.DELETED);
        assertThat(service.unreadCountsByEntity(ALICE, U, NotificationEntityType.INSIGHT)).containsOnly(entry("insight-3", 1L));
        assertThat(service.unreadCountsByEntity(BOB, U, NotificationEntityType.INSIGHT)).containsOnly(entry("insight-1", 1L));
        assertThat(mongoTemplate.getCollection("notification_read_states")
                .countDocuments(new Document("notificationId", "n6").append("status", "UNREAD"))).isEqualTo(1L);
        ArgumentCaptor<NotificationReadEvent> events = ArgumentCaptor.forClass(NotificationReadEvent.class);
        verify(readEventListener).onReadStateChanged(events.capture());
        NotificationReadEvent event = events.getValue();
        assertThat(event.recipientId()).isEqualTo(ALICE);
        assertThat(event.notificationIds()).containsExactlyInAnyOrder("n1", "n2", "n3");
        assertThat(event.transition()).isEqualTo(NotificationReadEvent.Transition.READ);
    }

    private void archive(String notificationId) {
        mongoTemplate.updateMulti(query(where("notificationId").is(notificationId)),
                Update.update("status", ReadStatus.ARCHIVED), NotificationReadState.class);
    }

    private ReadStatus statusOf(String notificationId) {
        NotificationReadState row = mongoTemplate.findOne(query(where("notificationId").is(notificationId)), NotificationReadState.class);
        return row.getStatus();
    }
}
