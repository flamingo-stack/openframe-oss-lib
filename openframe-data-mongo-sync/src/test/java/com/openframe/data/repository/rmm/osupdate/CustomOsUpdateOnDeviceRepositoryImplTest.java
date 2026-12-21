package com.openframe.data.repository.rmm.osupdate;

import com.openframe.core.exception.BadRequestException;
import com.openframe.data.document.rmm.osupdate.OsPlatform;
import com.openframe.data.document.rmm.osupdate.OsUpdate;
import com.openframe.data.document.rmm.osupdate.OsUpdateOnDevice;
import com.openframe.data.document.rmm.osupdate.OsUpdateOnDeviceStatus;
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
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class CustomOsUpdateOnDeviceRepositoryImplTest {

    private static final String TENANT_ID = "tenant-1";
    private static final String IDENTIFIER = "a1b2c3d4-0000-4444-8888-99aabbccddee:201";
    private static final String ROW_ID = "6aff19c07ce86a3f0386ff82";
    private static final String MACHINE_ID = "machine-1";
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

    @InjectMocks private CustomOsUpdateOnDeviceRepositoryImpl repository;

    private final OsUpdate osUpdate = OsUpdate.builder()
            .tenantId(TENANT_ID)
            .platform(OsPlatform.WINDOWS)
            .identifier(IDENTIFIER)
            .build();
    private final OsUpdateOnDevice pendingRow = OsUpdateOnDevice.builder()
            .id(ROW_ID)
            .pendingSince(PENDING_SINCE)
            .build();
    private final OsUpdateOnDevice installedRow = OsUpdateOnDevice.builder()
            .id("6aff19c07ce86a3f0386ff83")
            .installedAt(INSTALLED_AT)
            .build();

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"", " "})
    void findPage_noCursorAndFewerRowsWithTheSortValueThanThePage_thoseRowsThenTheRowsWithoutItByIdOfTheSameDirection(
            String cursor) {
        // setup
        when(mongoTemplate.find(queryCaptor.capture(), eq(OsUpdateOnDevice.class)))
                .thenReturn(List.of(pendingRow))
                .thenReturn(List.of(installedRow));
        Document expectedRowsWithValue = new Document("$and", List.of(OF_UPDATE, PENDING));
        Document expectedRowsWithoutValue = new Document("$and", List.of(OF_UPDATE, NOT_PENDING));

        // execution
        List<OsUpdateOnDevice> page =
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
        when(mongoTemplate.find(any(Query.class), eq(OsUpdateOnDevice.class))).thenReturn(List.of(pendingRow));

        // execution
        List<OsUpdateOnDevice> page =
                repository.findPage(osUpdate, OsUpdateDeviceFilter.NONE, NEWEST_PENDING_FIRST, null, 1);

        // verifications
        assertThat(page).containsExactly(pendingRow);
        verify(mongoTemplate, times(1)).find(any(Query.class), eq(OsUpdateOnDevice.class));
    }

    @Test
    void findPage_statusesAndOrganizations_bothInTheMatchOfBothReads() {
        // setup
        List<OsUpdateOnDeviceStatus> statuses = List.of(OsUpdateOnDeviceStatus.FAILED, OsUpdateOnDeviceStatus.INSTALLED);
        List<String> organizationIds = List.of("org-1");
        OsUpdateDeviceFilter filter = OsUpdateDeviceFilter.builder()
                .statuses(statuses)
                .organizationIds(organizationIds)
                .build();
        Document ofStatuses = new Document("status", new Document("$in", statuses));
        Document ofOrganizations = new Document("organizationId", new Document("$in", organizationIds));
        when(mongoTemplate.find(queryCaptor.capture(), eq(OsUpdateOnDevice.class))).thenReturn(List.of());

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
        when(mongoTemplate.find(queryCaptor.capture(), eq(OsUpdateOnDevice.class))).thenReturn(List.of(installedRow));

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
        when(mongoTemplate.find(queryCaptor.capture(), eq(OsUpdateOnDevice.class))).thenReturn(List.of(pendingRow));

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
        when(mongoTemplate.find(queryCaptor.capture(), eq(OsUpdateOnDevice.class))).thenReturn(List.of(installedRow));

        // execution
        List<OsUpdateOnDevice> page = repository.findPage(osUpdate, OsUpdateDeviceFilter.NONE, sort, cursor, 5);

        // verifications
        assertThat(page).containsExactly(installedRow);
        assertThat(queryCaptor.getValue().getQueryObject())
                .isEqualTo(new Document("$and", List.of(OF_UPDATE, NOT_PENDING, afterId)));
        assertThat(queryCaptor.getValue().getLimit()).isEqualTo(5);
        verify(mongoTemplate, times(1)).find(any(Query.class), eq(OsUpdateOnDevice.class));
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
        OsUpdateOnDevice restartPendingRow = OsUpdateOnDevice.builder()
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

    @Test
    void findPage_sortByStability_rowsWithAScoreByScoreThenTheOnesNotRated() {
        // setup
        OsUpdateSort lowestStabilityFirst = new OsUpdateSort("stability", true);
        OsUpdateOnDevice ratedRow = OsUpdateOnDevice.builder().id(ROW_ID).stabilityScore(2.5).build();
        when(mongoTemplate.find(queryCaptor.capture(), eq(OsUpdateOnDevice.class)))
                .thenReturn(List.of(ratedRow))
                .thenReturn(List.of(installedRow));
        Document rated = new Document("stabilityScore", new Document("$ne", null));
        Document notRated = new Document("stabilityScore", null);

        // execution
        List<OsUpdateOnDevice> page =
                repository.findPage(osUpdate, OsUpdateDeviceFilter.NONE, lowestStabilityFirst, null, 2);

        // verifications
        assertThat(page).containsExactly(ratedRow, installedRow);
        Query ratedRows = queryCaptor.getAllValues().get(0);
        Query notRatedRows = queryCaptor.getAllValues().get(1);
        assertThat(ratedRows.getQueryObject()).isEqualTo(new Document("$and", List.of(OF_UPDATE, rated)));
        assertThat(ratedRows.getSortObject().toJson())
                .isEqualTo(new Document("stabilityScore", 1).append("_id", 1).toJson());
        assertThat(notRatedRows.getQueryObject()).isEqualTo(new Document("$and", List.of(OF_UPDATE, notRated)));
    }

    @Test
    void findPage_cursorOfARatedRowDescending_rowsOfALowerScoreOrOfTheSameScoreWithALowerId() {
        // setup
        OsUpdateSort highestStabilityFirst = new OsUpdateSort("stability", false);
        String cursor = OsUpdateKeysetCursor.encode(3.5, ROW_ID);
        ObjectId rowId = new ObjectId(ROW_ID);
        Document lower = new Document("stabilityScore", new Document("$lt", 3.5));
        Document togetherLowerId = new Document("stabilityScore", 3.5).append("_id", new Document("$lt", rowId));
        Document afterCursor = new Document("$or", List.of(lower, togetherLowerId));
        Document rated = new Document("stabilityScore", new Document("$ne", null));
        when(mongoTemplate.find(queryCaptor.capture(), eq(OsUpdateOnDevice.class))).thenReturn(List.of(pendingRow));

        // execution
        repository.findPage(osUpdate, OsUpdateDeviceFilter.NONE, highestStabilityFirst, cursor, 1);

        // verifications
        assertThat(queryCaptor.getValue().getQueryObject())
                .isEqualTo(new Document("$and", List.of(OF_UPDATE, rated, afterCursor)));
    }

    @Test
    void findPage_sortByStabilityWithACursorOfATime_badRequestAndNothingRead() {
        // setup
        OsUpdateSort highestStabilityFirst = new OsUpdateSort("stability", false);
        String cursor = "not-a-number|" + ROW_ID;

        // execution
        BadRequestException ex = assertThrows(BadRequestException.class,
                () -> repository.findPage(osUpdate, OsUpdateDeviceFilter.NONE, highestStabilityFirst, cursor, 5));

        // verifications
        assertThat(ex.getMessage()).isEqualTo("Unparseable number in OS update cursor: not-a-number");
        verifyNoInteractions(mongoTemplate);
    }

    @Test
    void findPageOfDevice_noCursorAndFewerDatedRowsThanThePage_datedRowsByDateThenTheOthersById() {
        // setup
        OsUpdateSort latestFirst = new OsUpdateSort("date", false);
        List<OsUpdateOnDeviceStatus> statuses = List.of(OsUpdateOnDeviceStatus.FAILED);
        when(mongoTemplate.aggregate(aggregationCaptor.capture(), eq(OsUpdateOnDevice.class),
                eq(OsUpdateOnDevice.class)))
                .thenReturn(new AggregationResults<>(List.of(installedRow), new Document()))
                .thenReturn(new AggregationResults<>(List.of(pendingRow), new Document()));
        Document ofDevice = new Document("tenantId", TENANT_ID)
                .append("machineId", MACHINE_ID)
                .append("status", new Document("$in", statuses));
        Document date = new Document("$cond", new Document("if", new Document("$eq", List.of("$status", "FAILED")))
                .append("then", "$lastInstallFailedAt")
                .append("else", "$installedAt"));

        // execution
        List<OsUpdateOnDevice> page =
                repository.findPageOfDevice(TENANT_ID, MACHINE_ID, statuses, latestFirst, null, 3);

        // verifications
        assertThat(page).containsExactly(installedRow, pendingRow);
        List<Document> datedRows = aggregationCaptor.getAllValues().get(0).toPipeline(Aggregation.DEFAULT_CONTEXT);
        List<Document> rowsWithoutDate =
                aggregationCaptor.getAllValues().get(1).toPipeline(Aggregation.DEFAULT_CONTEXT);
        assertThat(datedRows).containsExactly(
                new Document("$match", ofDevice),
                new Document("$addFields", new Document("date", date)),
                new Document("$match", new Document("$and", List.of(new Document("date", new Document("$ne", null))))),
                new Document("$sort", new Document("date", -1).append("_id", -1)),
                new Document("$limit", 3L));
        assertThat(rowsWithoutDate.get(2))
                .isEqualTo(new Document("$match", new Document("$and", List.of(new Document("date", null)))));
        assertThat(rowsWithoutDate.get(3)).isEqualTo(new Document("$sort", new Document("_id", -1)));
        assertThat(rowsWithoutDate.get(4)).isEqualTo(new Document("$limit", 2L));
    }

    @Test
    void findPageOfDevice_cursorOfADatedRowAscending_rowsOfALaterDateOrOfTheSameDateWithAHigherId() {
        // setup
        OsUpdateSort earliestFirst = new OsUpdateSort("date", true);
        String cursor = OsUpdateKeysetCursor.encode(INSTALLED_AT, ROW_ID);
        ObjectId rowId = new ObjectId(ROW_ID);
        Document later = new Document("date", new Document("$gt", INSTALLED_AT));
        Document togetherHigherId = new Document("date", INSTALLED_AT).append("_id", new Document("$gt", rowId));
        when(mongoTemplate.aggregate(aggregationCaptor.capture(), eq(OsUpdateOnDevice.class),
                eq(OsUpdateOnDevice.class)))
                .thenReturn(new AggregationResults<>(List.of(installedRow), new Document()));

        // execution
        repository.findPageOfDevice(TENANT_ID, MACHINE_ID, List.of(), earliestFirst, cursor, 1);

        // verifications
        List<Document> pipeline = aggregationCaptor.getValue().toPipeline(Aggregation.DEFAULT_CONTEXT);
        assertThat(pipeline.get(0))
                .isEqualTo(new Document("$match", new Document("tenantId", TENANT_ID).append("machineId", MACHINE_ID)));
        assertThat(pipeline.get(2)).isEqualTo(new Document("$match", new Document("$and", List.of(
                new Document("date", new Document("$ne", null)),
                new Document("$or", List.of(later, togetherHigherId))))));
        verify(mongoTemplate, times(1))
                .aggregate(any(Aggregation.class), eq(OsUpdateOnDevice.class), eq(OsUpdateOnDevice.class));
    }

    @Test
    void findPageOfDevice_cursorOfARowWithoutADate_onlyTheRowsWithoutOneAfterThatId() {
        // setup
        OsUpdateSort latestFirst = new OsUpdateSort("date", false);
        String cursor = OsUpdateKeysetCursor.encode(null, ROW_ID);
        when(mongoTemplate.aggregate(aggregationCaptor.capture(), eq(OsUpdateOnDevice.class),
                eq(OsUpdateOnDevice.class)))
                .thenReturn(new AggregationResults<>(List.of(pendingRow), new Document()));

        // execution
        List<OsUpdateOnDevice> page = repository.findPageOfDevice(TENANT_ID, MACHINE_ID, null, latestFirst, cursor, 5);

        // verifications
        assertThat(page).containsExactly(pendingRow);
        List<Document> pipeline = aggregationCaptor.getValue().toPipeline(Aggregation.DEFAULT_CONTEXT);
        assertThat(pipeline.get(2)).isEqualTo(new Document("$match", new Document("$and", List.of(
                new Document("date", null),
                new Document("_id", new Document("$lt", new ObjectId(ROW_ID)))))));
        verify(mongoTemplate, times(1))
                .aggregate(any(Aggregation.class), eq(OsUpdateOnDevice.class), eq(OsUpdateOnDevice.class));
    }

    @ParameterizedTest
    @CsvSource({"FAILED, 2026-11-19T09:00:00Z", "INSTALLED, 2026-11-20T02:10:00Z", "NOT_INSTALLED, "})
    void encodeCursor_sortByDate_failTimeOfAFailedRowAndInstallTimeOfTheOthers(OsUpdateOnDeviceStatus status,
                                                                              Instant expectedDate) {
        // setup
        OsUpdateOnDevice row = OsUpdateOnDevice.builder()
                .id(ROW_ID)
                .status(status)
                .installedAt(status == OsUpdateOnDeviceStatus.NOT_INSTALLED ? null : INSTALLED_AT)
                .lastInstallFailedAt(Instant.parse("2026-11-19T09:00:00Z"))
                .build();

        // execution
        String cursor = repository.encodeCursor(row, new OsUpdateSort("date", false));

        // verifications
        assertThat(cursor).isEqualTo(OsUpdateKeysetCursor.encode(expectedDate, ROW_ID));
    }

    @Test
    void encodeCursor_sortByStabilityOrByScanTime_thatValueOfTheRowWithItsId() {
        // setup
        Instant lastScanAt = Instant.parse("2026-11-21T08:44:00Z");
        OsUpdateOnDevice row = OsUpdateOnDevice.builder().id(ROW_ID).stabilityScore(4.0).lastScanAt(lastScanAt).build();

        // execution
        String stabilityCursor = repository.encodeCursor(row, new OsUpdateSort("stability", false));
        String scanCursor = repository.encodeCursor(row, new OsUpdateSort("lastScanAt", false));

        // verifications
        assertThat(stabilityCursor).isEqualTo(OsUpdateKeysetCursor.encode(4.0, ROW_ID));
        assertThat(scanCursor).isEqualTo(OsUpdateKeysetCursor.encode(lastScanAt, ROW_ID));
    }

    @ParameterizedTest
    @CsvSource({"date, true", "installedAt, false", ", false"})
    void isSortableFieldOfDevice_onlyTheDate(String field, boolean expected) {
        // setup

        // execution
        boolean sortable = repository.isSortableFieldOfDevice(field);

        // verifications
        assertThat(sortable).isEqualTo(expected);
    }

    @Test
    void getDefaultSortOfDevice_latestDateFirst() {
        // setup

        // execution
        OsUpdateSort defaultSort = repository.getDefaultSortOfDevice();

        // verifications
        assertThat(defaultSort).isEqualTo(new OsUpdateSort("date", false));
    }

    @ParameterizedTest
    @CsvSource({"pendingSince, true", "installedAt, true", "lastScanAt, true", "stability, true",
            "stabilityScore, false", "status, false", ", false"})
    void isSortableField_theTimesTheScanAndTheStabilityOfARow(String field, boolean expected) {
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
}
