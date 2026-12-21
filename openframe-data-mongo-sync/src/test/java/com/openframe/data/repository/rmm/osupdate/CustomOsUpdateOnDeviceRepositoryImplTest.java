package com.openframe.data.repository.rmm.osupdate;

import com.openframe.core.exception.BadRequestException;
import com.openframe.data.document.rmm.osupdate.DeviceOsState;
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
import org.springframework.data.mongodb.core.query.Query;

import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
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
    void findPageOfDevice_noCursorAndFewerDatedRowsThanThePage_datedRowsByStatusTimeThenTheOthersById() {
        // setup
        OsUpdateSort latestFirst = new OsUpdateSort("date", false);
        List<OsUpdateOnDeviceStatus> statuses = List.of(OsUpdateOnDeviceStatus.FAILED);
        when(mongoTemplate.find(queryCaptor.capture(), eq(OsUpdateOnDevice.class)))
                .thenReturn(List.of(installedRow))
                .thenReturn(List.of(pendingRow));
        Document ofDevice = new Document("tenantId", TENANT_ID)
                .append("machineId", MACHINE_ID)
                .append("status", new Document("$in", statuses));
        Document dated = new Document("statusAt", new Document("$ne", null));
        Document notDated = new Document("statusAt", null);

        // execution
        List<OsUpdateOnDevice> page =
                repository.findPageOfDevice(TENANT_ID, MACHINE_ID, statuses, latestFirst, null, 3);

        // verifications
        assertThat(page).containsExactly(installedRow, pendingRow);
        Query datedRows = queryCaptor.getAllValues().get(0);
        Query rowsWithoutDate = queryCaptor.getAllValues().get(1);
        assertThat(datedRows.getQueryObject()).isEqualTo(new Document("$and", List.of(ofDevice, dated)));
        assertThat(datedRows.getSortObject().toJson())
                .isEqualTo(new Document("statusAt", -1).append("_id", -1).toJson());
        assertThat(datedRows.getLimit()).isEqualTo(3);
        assertThat(rowsWithoutDate.getQueryObject()).isEqualTo(new Document("$and", List.of(ofDevice, notDated)));
        assertThat(rowsWithoutDate.getSortObject().toJson()).isEqualTo(new Document("_id", -1).toJson());
        assertThat(rowsWithoutDate.getLimit()).isEqualTo(2);
    }

    @Test
    void findPageOfDevice_cursorOfADatedRowAscending_rowsOfALaterStatusTimeOrOfTheSameWithAHigherId() {
        // setup
        OsUpdateSort earliestFirst = new OsUpdateSort("date", true);
        String cursor = OsUpdateKeysetCursor.encode(INSTALLED_AT, ROW_ID);
        ObjectId rowId = new ObjectId(ROW_ID);
        Document ofDevice = new Document("tenantId", TENANT_ID).append("machineId", MACHINE_ID);
        Document later = new Document("statusAt", new Document("$gt", INSTALLED_AT));
        Document togetherHigherId = new Document("statusAt", INSTALLED_AT).append("_id", new Document("$gt", rowId));
        Document dated = new Document("statusAt", new Document("$ne", null));
        when(mongoTemplate.find(queryCaptor.capture(), eq(OsUpdateOnDevice.class))).thenReturn(List.of(installedRow));

        // execution
        repository.findPageOfDevice(TENANT_ID, MACHINE_ID, List.of(), earliestFirst, cursor, 1);

        // verifications
        assertThat(queryCaptor.getValue().getQueryObject()).isEqualTo(new Document("$and",
                List.of(ofDevice, dated, new Document("$or", List.of(later, togetherHigherId)))));
        verify(mongoTemplate, times(1)).find(any(Query.class), eq(OsUpdateOnDevice.class));
    }

    @Test
    void findPage_sortByLastScanWithNoCursor_statesOfTheDevicesOfTheRowsByScanThenTheRowsOfThePageInThatOrder() {
        // setup
        OsUpdateSort latestScanFirst = new OsUpdateSort("lastScanAt", false);
        DeviceOsState scannedState = DeviceOsState.builder().id(ROW_ID).machineId("machine-2")
                .lastScanAt(INSTALLED_AT).build();
        DeviceOsState notScannedState = DeviceOsState.builder().id("6aff19c07ce86a3f0386ff99").machineId("machine-1")
                .build();
        OsUpdateOnDevice rowOfMachine1 = OsUpdateOnDevice.builder().id("row-1").machineId("machine-1").build();
        OsUpdateOnDevice rowOfMachine2 = OsUpdateOnDevice.builder().id("row-2").machineId("machine-2").build();
        when(mongoTemplate.findDistinct(queryCaptor.capture(), eq("machineId"), eq(OsUpdateOnDevice.class),
                eq(String.class))).thenReturn(List.of("machine-1", "machine-2"));
        ArgumentCaptor<Query> stateQueryCaptor = ArgumentCaptor.forClass(Query.class);
        when(mongoTemplate.find(stateQueryCaptor.capture(), eq(DeviceOsState.class)))
                .thenReturn(List.of(scannedState))
                .thenReturn(List.of(notScannedState));
        ArgumentCaptor<Query> rowQueryCaptor = ArgumentCaptor.forClass(Query.class);
        when(mongoTemplate.find(rowQueryCaptor.capture(), eq(OsUpdateOnDevice.class)))
                .thenReturn(List.of(rowOfMachine1, rowOfMachine2));
        Document ofMachines = new Document("tenantId", TENANT_ID)
                .append("machineId", new Document("$in", List.of("machine-1", "machine-2")));
        Document ofPageMachines = new Document("machineId", new Document("$in", List.of("machine-2", "machine-1")));

        // execution
        List<OsUpdateOnDevice> page =
                repository.findPage(osUpdate, OsUpdateDeviceFilter.NONE, latestScanFirst, null, 2);

        // verifications
        assertThat(page).containsExactly(rowOfMachine2, rowOfMachine1);
        assertThat(queryCaptor.getValue().getQueryObject()).isEqualTo(new Document("$and", List.of(OF_UPDATE)));
        Query scannedStates = stateQueryCaptor.getAllValues().get(0);
        Query statesNotScanned = stateQueryCaptor.getAllValues().get(1);
        assertThat(scannedStates.getQueryObject()).isEqualTo(new Document("$and",
                List.of(ofMachines, new Document("lastScanAt", new Document("$ne", null)))));
        assertThat(scannedStates.getSortObject().toJson())
                .isEqualTo(new Document("lastScanAt", -1).append("_id", -1).toJson());
        assertThat(statesNotScanned.getQueryObject())
                .isEqualTo(new Document("$and", List.of(ofMachines, new Document("lastScanAt", null))));
        assertThat(statesNotScanned.getLimit()).isEqualTo(1);
        assertThat(rowQueryCaptor.getValue().getQueryObject())
                .isEqualTo(new Document("$and", List.of(OF_UPDATE, ofPageMachines)));
    }

    @Test
    void findPage_sortByLastScanWithACursorOfAScannedState_statesScannedEarlierOrAtTheSameTimeWithALowerId() {
        // setup
        OsUpdateSort latestScanFirst = new OsUpdateSort("lastScanAt", false);
        String cursor = OsUpdateKeysetCursor.encode(INSTALLED_AT, ROW_ID);
        ObjectId stateId = new ObjectId(ROW_ID);
        when(mongoTemplate.findDistinct(any(Query.class), eq("machineId"), eq(OsUpdateOnDevice.class),
                eq(String.class))).thenReturn(List.of("machine-1"));
        ArgumentCaptor<Query> stateQueryCaptor = ArgumentCaptor.forClass(Query.class);
        when(mongoTemplate.find(stateQueryCaptor.capture(), eq(DeviceOsState.class))).thenReturn(List.of());
        Document earlier = new Document("lastScanAt", new Document("$lt", INSTALLED_AT));
        Document togetherLowerId = new Document("lastScanAt", INSTALLED_AT).append("_id", new Document("$lt", stateId));

        // execution
        List<OsUpdateOnDevice> page =
                repository.findPage(osUpdate, OsUpdateDeviceFilter.NONE, latestScanFirst, cursor, 1);

        // verifications
        assertThat(page).isEmpty();
        assertThat(stateQueryCaptor.getAllValues().get(0).getQueryObject().get("$and", List.class).get(2))
                .isEqualTo(new Document("$or", List.of(earlier, togetherLowerId)));
        verify(mongoTemplate, never()).find(any(Query.class), eq(OsUpdateOnDevice.class));
    }

    @Test
    void findPage_sortByLastScanOfAnUpdateOnNoDevice_emptyAndNoStateRead() {
        // setup
        when(mongoTemplate.findDistinct(any(Query.class), eq("machineId"), eq(OsUpdateOnDevice.class),
                eq(String.class))).thenReturn(List.of());

        // execution
        List<OsUpdateOnDevice> page = repository.findPage(
                osUpdate, OsUpdateDeviceFilter.NONE, new OsUpdateSort("lastScanAt", true), null, 20);

        // verifications
        assertThat(page).isEmpty();
        verify(mongoTemplate, never()).find(any(Query.class), eq(DeviceOsState.class));
    }

    @Test
    void encodeCursor_sortByDate_statusTimeOfTheRowWithItsId() {
        // setup
        OsUpdateOnDevice row = OsUpdateOnDevice.builder().id(ROW_ID).statusAt(INSTALLED_AT).build();

        // execution
        String cursor = repository.encodeCursor(row, new OsUpdateSort("date", false));

        // verifications
        assertThat(cursor).isEqualTo(OsUpdateKeysetCursor.encode(INSTALLED_AT, ROW_ID));
    }

    @Test
    void encodeCursor_sortByStability_scoreOfTheRowWithItsId() {
        // setup
        OsUpdateOnDevice row = OsUpdateOnDevice.builder().id(ROW_ID).stabilityScore(4.0).build();

        // execution
        String stabilityCursor = repository.encodeCursor(row, new OsUpdateSort("stability", false));

        // verifications
        assertThat(stabilityCursor).isEqualTo(OsUpdateKeysetCursor.encode(4.0, ROW_ID));
    }

    @Test
    void encodeCursorWithState_sortByLastScan_scanTimeOfTheStateWithTheStateId() {
        // setup
        OsUpdateOnDevice row = OsUpdateOnDevice.builder().id(ROW_ID).build();
        DeviceOsState deviceOsState = DeviceOsState.builder().id("6aff19c07ce86a3f0386ff99")
                .lastScanAt(INSTALLED_AT).build();

        // execution
        String cursor = repository.encodeCursor(row, deviceOsState, new OsUpdateSort("lastScanAt", false));

        // verifications
        assertThat(cursor).isEqualTo(OsUpdateKeysetCursor.encode(INSTALLED_AT, "6aff19c07ce86a3f0386ff99"));
    }

    @Test
    void encodeCursorWithState_sortOfTheRow_cursorOfTheRowAsWithoutTheState() {
        // setup
        DeviceOsState deviceOsState = DeviceOsState.builder().id("6aff19c07ce86a3f0386ff99")
                .lastScanAt(INSTALLED_AT).build();

        // execution
        String cursor = repository.encodeCursor(pendingRow, deviceOsState, NEWEST_PENDING_FIRST);

        // verifications
        assertThat(cursor).isEqualTo(OsUpdateKeysetCursor.encode(PENDING_SINCE, ROW_ID));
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
