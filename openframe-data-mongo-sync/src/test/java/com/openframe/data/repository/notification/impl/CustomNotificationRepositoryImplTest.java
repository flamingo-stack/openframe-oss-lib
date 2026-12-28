package com.openframe.data.repository.notification.impl;

import com.openframe.core.exception.InvalidCursorException;
import com.openframe.data.document.notification.Notification;
import com.openframe.data.document.notification.NotificationCategory;
import com.openframe.data.document.notification.NotificationEntityType;
import com.openframe.data.document.notification.NotificationReadState;
import com.openframe.data.document.notification.NotificationSeverity;
import com.openframe.data.document.notification.ReadStatus;
import com.openframe.data.document.notification.RecipientType;
import com.openframe.data.mongo.TenantAwareMongoTemplate;
import com.openframe.data.repository.notification.NotificationPage;
import com.openframe.data.repository.notification.NotificationReadStateFilter;
import org.bson.Document;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;

import java.util.Collections;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class CustomNotificationRepositoryImplTest {

    private static final String RECIPIENT_ID = "user-1";
    private static final String TENANT_ID = "tenant-1";
    private static final String NOTIFICATION_ID = "65f1a2b3c4d5e6f708192a3b";
    private static final List<NotificationCategory> APPROVAL_CATEGORIES =
            List.of(NotificationCategory.TICKETS, NotificationCategory.MINGO);
    private static final List<String> APPROVAL_TYPES = List.of("TICKET_APPROVAL_REQUEST", "MINGO_APPROVAL_REQUEST");

    @Mock private TenantAwareMongoTemplate mongoTemplate;

    @Captor private ArgumentCaptor<Query> queryCaptor;

    private CustomNotificationRepositoryImpl repository;

    @BeforeEach
    void setUp() {
        repository = new CustomNotificationRepositoryImpl(mongoTemplate);
    }

    @Test
    void findPageForRecipient_categoriesTypesAndSeverities_readStatesNarrowedByEachWithIn() {
        // setup
        stubTenant();
        stubEmptyReadStates();
        NotificationReadStateFilter filter = NotificationReadStateFilter.builder()
                .read(false)
                .categories(APPROVAL_CATEGORIES)
                .types(APPROVAL_TYPES)
                .severities(List.of(NotificationSeverity.WARNING))
                .build();

        // execution
        repository.findPageForRecipient(RECIPIENT_ID, RecipientType.USER, filter, null, false, Sort.Direction.DESC, 10);

        // verifications
        Document query = readStateQuery();
        assertThat(query.get("category", Document.class)).containsEntry("$in", APPROVAL_CATEGORIES);
        assertThat(query.get("type", Document.class)).containsEntry("$in", APPROVAL_TYPES);
        assertThat(query.get("severity", Document.class)).containsEntry("$in", List.of(NotificationSeverity.WARNING));
    }

    @Test
    void findPageForRecipient_noNarrowing_onlyRecipientAndStatusMentioned() {
        // setup
        stubTenant();
        stubEmptyReadStates();

        // execution
        repository.findPageForRecipient(RECIPIENT_ID, RecipientType.USER, NotificationReadStateFilter.NONE,
                null, false, Sort.Direction.DESC, 10);

        // verifications
        assertThat(readStateQuery())
                .containsKeys("tenantId", "recipientId", "recipientType", "status")
                .doesNotContainKeys("category", "type", "severity", "title", "notificationId");
    }

    // The legacy read-and-search overload keeps working for the callers that never narrow further.
    @Test
    void findPageForRecipient_legacyReadAndSearchArguments_sameCriteriaAsTheFilterForm() {
        // setup
        stubTenant();
        stubEmptyReadStates();

        // execution
        repository.findPageForRecipient(RECIPIENT_ID, RecipientType.USER, false, "alert", null, false, 10);

        // verifications
        assertThat(readStateQuery())
                .containsEntry("status", ReadStatus.UNREAD)
                .containsKey("title");
    }

    @Test
    void countForRecipient_always_countsWithTheSameNarrowingAsThePageButNoCursor() {
        // setup
        stubTenant();
        when(mongoTemplate.count(any(Query.class), eq(NotificationReadState.class))).thenReturn(3L);
        NotificationReadStateFilter filter = NotificationReadStateFilter.builder()
                .read(false)
                .categories(APPROVAL_CATEGORIES)
                .search("alert")
                .build();

        // execution
        long count = repository.countForRecipient(RECIPIENT_ID, RecipientType.USER, filter);

        // verifications
        verify(mongoTemplate).count(queryCaptor.capture(), eq(NotificationReadState.class));
        Document query = queryCaptor.getValue().getQueryObject();
        assertThat(count).isEqualTo(3L);
        assertThat(query)
                .containsEntry("tenantId", TENANT_ID)
                .containsEntry("recipientId", RECIPIENT_ID)
                .containsEntry("recipientType", RecipientType.USER)
                .containsEntry("status", ReadStatus.UNREAD)
                .containsKeys("category", "title")
                .doesNotContainKey("notificationId");
    }

    @Test
    void findPageForRecipient_entityFilter_readStatesNarrowedToThatEntityTypeAndId() {
        // setup
        stubTenant();
        stubEmptyReadStates();
        NotificationReadStateFilter filter = NotificationReadStateFilter.builder()
                .read(false)
                .entityType(NotificationEntityType.DEVICE)
                .entityId("machine-1")
                .build();

        // execution
        repository.findPageForRecipient(RECIPIENT_ID, RecipientType.USER, filter, null, false, Sort.Direction.DESC, 10);

        // verifications
        assertThat(readStateQuery())
                .containsEntry("entityType", NotificationEntityType.DEVICE)
                .containsEntry("entityId", "machine-1")
                .containsEntry("status", ReadStatus.UNREAD);
    }

    @Test
    void findPageForRecipient_noEntityFilter_entityFieldsNotMentioned() {
        // setup
        stubTenant();
        stubEmptyReadStates();

        // execution
        repository.findPageForRecipient(RECIPIENT_ID, RecipientType.USER, NotificationReadStateFilter.NONE,
                null, false, Sort.Direction.DESC, 10);

        // verifications
        assertThat(readStateQuery()).doesNotContainKeys("entityType", "entityId");
    }

    @Test
    void countForRecipient_entityFilter_countsWithTheSameEntityNarrowing() {
        // setup
        stubTenant();
        when(mongoTemplate.count(any(Query.class), eq(NotificationReadState.class))).thenReturn(2L);
        NotificationReadStateFilter filter = NotificationReadStateFilter.builder()
                .entityType(NotificationEntityType.INSIGHT)
                .entityId("insight-1")
                .build();

        // execution
        long count = repository.countForRecipient(RECIPIENT_ID, RecipientType.USER, filter);

        // verifications
        assertThat(count).isEqualTo(2L);
        verify(mongoTemplate).count(queryCaptor.capture(), eq(NotificationReadState.class));
        assertThat(queryCaptor.getValue().getQueryObject())
                .containsEntry("entityType", NotificationEntityType.INSIGHT)
                .containsEntry("entityId", "insight-1");
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "not-a-notification-id",
            "65f1a2b3c4d5e6f708192a3",
            "65f1a2b3c4d5e6f708192a3b|1700000000123",
            "zzf1a2b3c4d5e6f708192a3b"
    })
    void findPageForRecipient_cursorThatIsNotANotificationId_throwsInvalidCursor(String cursor) {
        // execution
        Throwable thrown = catchThrowable(() -> repository.findPageForRecipient(RECIPIENT_ID, RecipientType.USER,
                NotificationReadStateFilter.NONE, cursor, false, Sort.Direction.DESC, 10));

        // verifications
        assertThat(thrown).isInstanceOf(InvalidCursorException.class).hasMessage("Invalid cursor");
        verify(mongoTemplate, never()).find(any(Query.class), eq(NotificationReadState.class));
    }

    @ParameterizedTest
    @CsvSource({
            "DESC, false, $lt",
            "DESC, true, $gt",
            "ASC, false, $gt",
            "ASC, true, $lt"
    })
    void findPageForRecipient_notificationIdCursor_stillPagesPastThatId(
            Sort.Direction direction, boolean backward, String operator) {
        // setup
        stubTenant();
        stubEmptyReadStates();
        Document pastId = new Document(operator, NOTIFICATION_ID);

        // execution
        repository.findPageForRecipient(RECIPIENT_ID, RecipientType.USER, NotificationReadStateFilter.NONE,
                NOTIFICATION_ID, backward, direction, 10);

        // verifications
        assertThat(readStateQuery()).containsEntry("notificationId", pastId);
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"", " "})
    void findPageForRecipient_blankCursor_firstPageWithoutAnIdBound(String cursor) {
        // setup
        stubTenant();
        stubEmptyReadStates();

        // execution
        repository.findPageForRecipient(RECIPIENT_ID, RecipientType.USER, NotificationReadStateFilter.NONE,
                cursor, false, Sort.Direction.DESC, 10);

        // verifications
        assertThat(readStateQuery()).doesNotContainKey("notificationId");
    }

    @Test
    void findPageForRecipient_firstRowsHaveNoNotification_nextRowsReadPastThemAndPageCutToLimit() {
        // setup
        when(mongoTemplate.tenantCriteria()).thenAnswer(call -> Criteria.where("tenantId").is(TENANT_ID));
        String newer = "65f1a2b3c4d5e6f708192a3d";
        String older = "65f1a2b3c4d5e6f708192a3c";
        when(mongoTemplate.find(any(Query.class), eq(NotificationReadState.class)))
                .thenReturn(List.of(readState("ffffffff-0000-3000-8000-000000000001"), readState(newer)))
                .thenReturn(List.of(readState(older), readState(NOTIFICATION_ID)));
        when(mongoTemplate.find(any(Query.class), eq(Notification.class)))
                .thenReturn(List.of(notification(newer)))
                .thenReturn(List.of(notification(older), notification(NOTIFICATION_ID)));

        // execution
        NotificationPage page = repository.findPageForRecipient(RECIPIENT_ID, RecipientType.USER,
                NotificationReadStateFilter.NONE, null, false, Sort.Direction.DESC, 2);

        // verifications
        assertThat(page.items()).extracting(item -> item.notification().getId()).containsExactly(newer, older);
        verify(mongoTemplate, times(2)).find(queryCaptor.capture(), eq(NotificationReadState.class));
        assertThat(queryCaptor.getAllValues()).extracting(Query::getLimit).containsExactly(2, 4);
        assertThat(queryCaptor.getAllValues().getLast().getQueryObject())
                .containsEntry("notificationId", new Document("$lt", newer));
    }

    @Test
    void findPageForRecipient_fullFirstPage_readsRowsOnce() {
        // setup
        stubTenant();
        when(mongoTemplate.find(any(Query.class), eq(NotificationReadState.class)))
                .thenReturn(List.of(readState(NOTIFICATION_ID)));
        when(mongoTemplate.find(any(Query.class), eq(Notification.class)))
                .thenReturn(List.of(notification(NOTIFICATION_ID)));

        // execution
        NotificationPage page = repository.findPageForRecipient(RECIPIENT_ID, RecipientType.USER,
                NotificationReadStateFilter.NONE, null, false, Sort.Direction.DESC, 1);

        // verifications
        assertThat(page.items()).hasSize(1);
        verify(mongoTemplate, times(1)).find(any(Query.class), eq(NotificationReadState.class));
    }

    @Test
    void findPageForRecipient_rowsWithoutNotificationNeverEnd_stopsAfterTwentyReads() {
        // setup
        when(mongoTemplate.tenantCriteria()).thenAnswer(call -> Criteria.where("tenantId").is(TENANT_ID));
        when(mongoTemplate.find(any(Query.class), eq(NotificationReadState.class))).thenAnswer(call ->
                Collections.nCopies(call.<Query>getArgument(0).getLimit(), readState("ffffffff-0000-3000-8000-000000000001")));

        // execution
        NotificationPage page = repository.findPageForRecipient(RECIPIENT_ID, RecipientType.USER,
                NotificationReadStateFilter.NONE, null, false, Sort.Direction.DESC, 26);

        // verifications
        assertThat(page.items()).isEmpty();
        verify(mongoTemplate, times(20)).find(queryCaptor.capture(), eq(NotificationReadState.class));
        assertThat(queryCaptor.getAllValues()).extracting(Query::getLimit)
                .startsWith(26, 52, 104, 208, 416, 500).endsWith(500);
    }

    @Test
    void findPageForRecipient_onlyRowsWithoutNotification_emptyPageAfterLastRow() {
        // setup
        when(mongoTemplate.tenantCriteria()).thenAnswer(call -> Criteria.where("tenantId").is(TENANT_ID));
        String lastRow = "ffffffff-0000-3000-8000-000000000001";
        when(mongoTemplate.find(any(Query.class), eq(NotificationReadState.class)))
                .thenReturn(List.of(readState("ffffffff-0000-3000-8000-000000000002"), readState(lastRow)))
                .thenReturn(List.of());

        // execution
        NotificationPage page = repository.findPageForRecipient(RECIPIENT_ID, RecipientType.USER,
                NotificationReadStateFilter.NONE, null, false, Sort.Direction.DESC, 2);

        // verifications
        assertThat(page.items()).isEmpty();
        verify(mongoTemplate, times(2)).find(queryCaptor.capture(), eq(NotificationReadState.class));
        assertThat(queryCaptor.getAllValues().getLast().getQueryObject())
                .containsEntry("notificationId", new Document("$lt", lastRow));
        verify(mongoTemplate, never()).find(any(Query.class), eq(Notification.class));
    }

    private static NotificationReadState readState(String notificationId) {
        return NotificationReadState.builder().notificationId(notificationId).status(ReadStatus.UNREAD).build();
    }

    private static Notification notification(String id) {
        return Notification.builder().id(id).build();
    }

    private void stubTenant() {
        when(mongoTemplate.tenantCriteria()).thenReturn(Criteria.where("tenantId").is(TENANT_ID));
    }

    private void stubEmptyReadStates() {
        when(mongoTemplate.find(any(Query.class), eq(NotificationReadState.class))).thenReturn(List.of());
    }

    private Document readStateQuery() {
        verify(mongoTemplate).find(queryCaptor.capture(), eq(NotificationReadState.class));
        return queryCaptor.getValue().getQueryObject();
    }
}
