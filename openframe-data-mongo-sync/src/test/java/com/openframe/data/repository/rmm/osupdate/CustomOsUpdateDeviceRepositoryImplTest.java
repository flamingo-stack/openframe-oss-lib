package com.openframe.data.repository.rmm.osupdate;

import com.openframe.core.exception.BadRequestException;
import com.openframe.data.document.rmm.osupdate.OsPlatform;
import com.openframe.data.document.rmm.osupdate.OsUpdate;
import com.openframe.data.document.rmm.osupdate.OsUpdateDevice;
import com.openframe.data.document.rmm.osupdate.OsUpdateDeviceStatus;
import org.bson.Document;
import org.bson.types.ObjectId;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.aggregation.Aggregation;
import org.springframework.data.mongodb.core.aggregation.AggregationResults;
import org.springframework.data.mongodb.core.query.Query;

import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class CustomOsUpdateDeviceRepositoryImplTest {

    private static final String TENANT_ID = "tenant-1";
    private static final String IDENTIFIER = "a1b2c3d4-0000-4444-8888-99aabbccddee:201";
    private static final String ROW_ID = "6aff19c07ce86a3f0386ff82";
    private static final Instant PENDING_SINCE = Instant.parse("2026-11-18T07:02:11Z");
    private static final Instant INSTALLED_AT = Instant.parse("2026-11-20T02:10:00Z");
    private static final OsUpdateSort NEWEST_PENDING_FIRST = new OsUpdateSort("pendingSince", false);
    private static final OsUpdateSort OLDEST_INSTALLED_FIRST = new OsUpdateSort("installedAt", true);
    private static final Document OF_UPDATE = new Document("tenantId", TENANT_ID)
            .append("platform", OsPlatform.WINDOWS)
            .append("identifier", IDENTIFIER);
    private static final Document PENDING = new Document("pendingSince", new Document("$ne", null));
    private static final Document NOT_PENDING = new Document("pendingSince", null);

    @Mock private MongoTemplate mongoTemplate;

    @Captor private ArgumentCaptor<Query> queryCaptor;
    @Captor private ArgumentCaptor<Aggregation> aggregationCaptor;

    @InjectMocks private CustomOsUpdateDeviceRepositoryImpl repository;

    private final OsUpdate osUpdate = OsUpdate.builder()
            .tenantId(TENANT_ID)
            .platform(OsPlatform.WINDOWS)
            .identifier(IDENTIFIER)
            .build();
    private final OsUpdateDevice pendingRow = OsUpdateDevice.builder()
            .id(ROW_ID)
            .pendingSince(PENDING_SINCE)
            .build();
    private final OsUpdateDevice installedRow = OsUpdateDevice.builder()
            .id("6aff19c07ce86a3f0386ff83")
            .installedAt(INSTALLED_AT)
            .build();

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"", " "})
    void findPage_noCursorAndFewerRowsWithTheSortValueThanThePage_thoseRowsThenTheRowsWithoutItByIdOfTheSameDirection(
            String cursor) {
        // setup
        when(mongoTemplate.find(queryCaptor.capture(), eq(OsUpdateDevice.class)))
                .thenReturn(List.of(pendingRow))
                .thenReturn(List.of(installedRow));
        Document expectedRowsWithValue = new Document("$and", List.of(OF_UPDATE, PENDING));
        Document expectedRowsWithoutValue = new Document("$and", List.of(OF_UPDATE, NOT_PENDING));

        // execution
        List<OsUpdateDevice> page =
                repository.findPage(osUpdate, OsUpdateDeviceFilter.NONE, NEWEST_PENDING_FIRST, cursor, 3);

        // verifications
        assertThat(page).containsExactly(pendingRow, installedRow);
        Query rowsWithValue = queryCaptor.getAllValues().get(0);
        Query rowsWithoutValue = queryCaptor.getAllValues().get(1);
        assertThat(rowsWithValue.getQueryObject()).isEqualTo(expectedRowsWithValue);
        assertThat(rowsWithValue.getSortObject().toJson())
                .isEqualTo(new Document("pendingSince", -1).append("_id", -1).toJson());
        assertThat(rowsWithValue.getLimit()).isEqualTo(3);
        assertThat(rowsWithoutValue.getQueryObject()).isEqualTo(expectedRowsWithoutValue);
        assertThat(rowsWithoutValue.getSortObject().toJson()).isEqualTo(new Document("_id", -1).toJson());
        assertThat(rowsWithoutValue.getLimit()).isEqualTo(2);
    }

    @Test
    void findPage_rowsWithTheSortValueFillThePage_rowsWithoutItNotRead() {
        // setup
        when(mongoTemplate.find(any(Query.class), eq(OsUpdateDevice.class))).thenReturn(List.of(pendingRow));

        // execution
        List<OsUpdateDevice> page =
                repository.findPage(osUpdate, OsUpdateDeviceFilter.NONE, NEWEST_PENDING_FIRST, null, 1);

        // verifications
        assertThat(page).containsExactly(pendingRow);
        verify(mongoTemplate, times(1)).find(any(Query.class), eq(OsUpdateDevice.class));
    }

    @Test
    void findPage_statusesAndOrganizations_bothInTheMatchOfBothReads() {
        // setup
        List<OsUpdateDeviceStatus> statuses = List.of(OsUpdateDeviceStatus.FAILED, OsUpdateDeviceStatus.INSTALLED);
        List<String> organizationIds = List.of("org-1");
        OsUpdateDeviceFilter filter = OsUpdateDeviceFilter.builder()
                .statuses(statuses)
                .organizationIds(organizationIds)
                .build();
        Document ofStatuses = new Document("status", new Document("$in", statuses));
        Document ofOrganizations = new Document("organizationId", new Document("$in", organizationIds));
        when(mongoTemplate.find(queryCaptor.capture(), eq(OsUpdateDevice.class))).thenReturn(List.of());

        // execution
        repository.findPage(osUpdate, filter, NEWEST_PENDING_FIRST, null, 20);

        // verifications
        assertThat(queryCaptor.getAllValues().get(0).getQueryObject())
                .isEqualTo(new Document("$and", List.of(OF_UPDATE, ofStatuses, ofOrganizations, PENDING)));
        assertThat(queryCaptor.getAllValues().get(1).getQueryObject())
                .isEqualTo(new Document("$and", List.of(OF_UPDATE, ofStatuses, ofOrganizations, NOT_PENDING)));
    }

    @Test
    void findPage_cursorOfARowWithTheSortValueAscending_rowsLaterOrOfTheSameTimeWithAHigherId() {
        // setup
        String cursor = OsUpdateKeysetCursor.encode(INSTALLED_AT, ROW_ID);
        ObjectId rowId = new ObjectId(ROW_ID);
        Document later = new Document("installedAt", new Document("$gt", INSTALLED_AT));
        Document togetherHigherId = new Document("installedAt", INSTALLED_AT).append("_id", new Document("$gt", rowId));
        Document afterCursor = new Document("$or", List.of(later, togetherHigherId));
        Document installed = new Document("installedAt", new Document("$ne", null));
        when(mongoTemplate.find(queryCaptor.capture(), eq(OsUpdateDevice.class))).thenReturn(List.of(installedRow));

        // execution
        repository.findPage(osUpdate, OsUpdateDeviceFilter.NONE, OLDEST_INSTALLED_FIRST, cursor, 1);

        // verifications
        Query query = queryCaptor.getValue();
        assertThat(query.getQueryObject()).isEqualTo(new Document("$and", List.of(OF_UPDATE, installed, afterCursor)));
        assertThat(query.getSortObject().toJson())
                .isEqualTo(new Document("installedAt", 1).append("_id", 1).toJson());
    }

    @Test
    void findPage_cursorOfARowWithTheSortValueDescending_rowsEarlierOrOfTheSameTimeWithALowerId() {
        // setup
        String cursor = OsUpdateKeysetCursor.encode(PENDING_SINCE, ROW_ID);
        ObjectId rowId = new ObjectId(ROW_ID);
        Document earlier = new Document("pendingSince", new Document("$lt", PENDING_SINCE));
        Document togetherLowerId = new Document("pendingSince", PENDING_SINCE).append("_id", new Document("$lt", rowId));
        Document afterCursor = new Document("$or", List.of(earlier, togetherLowerId));
        when(mongoTemplate.find(queryCaptor.capture(), eq(OsUpdateDevice.class))).thenReturn(List.of(pendingRow));

        // execution
        repository.findPage(osUpdate, OsUpdateDeviceFilter.NONE, NEWEST_PENDING_FIRST, cursor, 1);

        // verifications
        assertThat(queryCaptor.getValue().getQueryObject())
                .isEqualTo(new Document("$and", List.of(OF_UPDATE, PENDING, afterCursor)));
    }

    @ParameterizedTest
    @CsvSource({"false, $lt", "true, $gt"})
    void findPage_cursorOfARowWithoutTheSortValue_onlyTheRowsWithoutItAfterThatId(boolean ascending, String operator) {
        // setup
        OsUpdateSort sort = new OsUpdateSort("pendingSince", ascending);
        String cursor = OsUpdateKeysetCursor.encode(null, ROW_ID);
        Document afterId = new Document("_id", new Document(operator, new ObjectId(ROW_ID)));
        when(mongoTemplate.find(queryCaptor.capture(), eq(OsUpdateDevice.class))).thenReturn(List.of(installedRow));

        // execution
        List<OsUpdateDevice> page = repository.findPage(osUpdate, OsUpdateDeviceFilter.NONE, sort, cursor, 5);

        // verifications
        assertThat(page).containsExactly(installedRow);
        assertThat(queryCaptor.getValue().getQueryObject())
                .isEqualTo(new Document("$and", List.of(OF_UPDATE, NOT_PENDING, afterId)));
        assertThat(queryCaptor.getValue().getLimit()).isEqualTo(5);
        verify(mongoTemplate, times(1)).find(any(Query.class), eq(OsUpdateDevice.class));
    }

    @Test
    void findPage_cursorWhoseIdIsNotAnObjectId_badRequestAndNothingRead() {
        // setup
        String cursor = OsUpdateKeysetCursor.encode(null, "not-an-id");

        // execution
        BadRequestException ex = assertThrows(BadRequestException.class,
                () -> repository.findPage(osUpdate, OsUpdateDeviceFilter.NONE, NEWEST_PENDING_FIRST, cursor, 5));

        // verifications
        assertThat(ex.getMessage()).isEqualTo("Invalid ObjectId in OS update device cursor: not-an-id");
        verifyNoInteractions(mongoTemplate);
    }

    @Test
    void encodeCursor_sortByPendingOrByInstallTime_thatTimeOfTheRowWithItsId() {
        // setup
        OsUpdateDevice restartPendingRow = OsUpdateDevice.builder()
                .id(ROW_ID)
                .pendingSince(PENDING_SINCE)
                .installedAt(INSTALLED_AT)
                .build();

        // execution
        String pendingCursor = repository.encodeCursor(restartPendingRow, NEWEST_PENDING_FIRST);
        String installedCursor = repository.encodeCursor(restartPendingRow, OLDEST_INSTALLED_FIRST);
        String cursorWithoutValue = repository.encodeCursor(installedRow, NEWEST_PENDING_FIRST);

        // verifications
        assertThat(pendingCursor).isEqualTo(OsUpdateKeysetCursor.encode(PENDING_SINCE, ROW_ID));
        assertThat(installedCursor).isEqualTo(OsUpdateKeysetCursor.encode(INSTALLED_AT, ROW_ID));
        assertThat(cursorWithoutValue).isEqualTo(OsUpdateKeysetCursor.encode(null, installedRow.getId()));
    }

    @ParameterizedTest
    @CsvSource({"pendingSince, true", "installedAt, true", "status, false", "lastScanAt, false", ", false"})
    void isSortableField_onlyTheTwoTimesOfARow(String field, boolean expected) {
        // setup

        // execution
        boolean sortable = repository.isSortableField(field);

        // verifications
        assertThat(sortable).isEqualTo(expected);
    }

    @Test
    void getDefaultSort_newestPendingFirst() {
        // setup

        // execution
        OsUpdateSort defaultSort = repository.getDefaultSort();

        // verifications
        assertThat(defaultSort).isEqualTo(NEWEST_PENDING_FIRST);
    }

    @Test
    @SuppressWarnings("unchecked")
    void countByStatus_filterWithStatusesAndOrganizations_devicesOfTheOrganizationsInEveryStatusGroupedByStatus() {
        // setup
        List<String> organizationIds = List.of("org-1");
        OsUpdateDeviceFilter filter = OsUpdateDeviceFilter.builder()
                .statuses(List.of(OsUpdateDeviceStatus.FAILED))
                .organizationIds(organizationIds)
                .build();
        List<OsUpdateDeviceStatusCount> counted =
                List.of(new OsUpdateDeviceStatusCount(OsUpdateDeviceStatus.INSTALLED, 19L));
        AggregationResults<OsUpdateDeviceStatusCount> results = mock(AggregationResults.class);
        when(results.getMappedResults()).thenReturn(counted);
        when(mongoTemplate.aggregate(aggregationCaptor.capture(), eq(OsUpdateDevice.class),
                eq(OsUpdateDeviceStatusCount.class))).thenReturn(results);
        Document ofOrganizations = new Document("organizationId", new Document("$in", organizationIds));
        Document expectedMatch = new Document("$match", new Document("$and", List.of(OF_UPDATE, ofOrganizations)));
        Document expectedGroup = new Document("$group",
                new Document("_id", "$status").append("deviceCount", new Document("$sum", 1)));

        // execution
        List<OsUpdateDeviceStatusCount> statusCounts = repository.countByStatus(osUpdate, filter);

        // verifications
        assertThat(statusCounts).isEqualTo(counted);
        List<Document> pipeline = aggregationCaptor.getValue().toPipeline(Aggregation.DEFAULT_CONTEXT);
        assertThat(pipeline).containsExactly(expectedMatch, expectedGroup);
    }
}
