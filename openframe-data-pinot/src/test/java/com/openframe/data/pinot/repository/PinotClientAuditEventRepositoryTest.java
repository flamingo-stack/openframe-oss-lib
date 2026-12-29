package com.openframe.data.pinot.repository;

import com.openframe.data.pinot.model.AuditEventCountColumn;
import com.openframe.data.pinot.model.AuditEventProjection;
import com.openframe.data.pinot.model.AuditEventQueryFilter;
import com.openframe.data.pinot.model.AuditEventResultCounts;
import com.openframe.data.pinot.model.AuditEventSearch;
import com.openframe.data.repository.cursor.KeysetCursor;
import org.apache.pinot.client.Connection;
import org.apache.pinot.client.ResultSet;
import org.apache.pinot.client.ResultSetGroup;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.Sort;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class PinotClientAuditEventRepositoryTest {

    private static final Instant FROM = Instant.ofEpochMilli(1000);
    private static final String HIDDEN_ACTIONS = "action NOT IN \\([^)]*'tenant\\.delete'";
    private static final String NEWEST_FIRST = Sort.Direction.DESC.name();
    private static final String OLDEST_FIRST = Sort.Direction.ASC.name();

    @Mock private Connection connection;
    @Mock private ResultSetGroup resultSetGroup;
    @Mock private ResultSet resultSet;
    @Captor private ArgumentCaptor<String> queryCaptor;
    private PinotClientAuditEventRepository repository;

    @BeforeEach
    void setUp() {
        repository = new PinotClientAuditEventRepository(connection, "audit_events");
    }

    @Test
    void findEvents_anyFilter_leavesOutInternalActions() {
        findEvents(filter().build());

        assertThat(executedQuery()).containsPattern(HIDDEN_ACTIONS);
    }

    @Test
    void findEvents_detailsAsked_selectsThemBesideTheListColumns() {
        // setup
        AuditEventQueryFilter withDetails = filter().withDetails(true).build();

        // execution
        findEvents(withDetails);

        // verifications
        assertThat(executedQuery()).containsPattern("SELECT .*targetName.*details.* FROM");
    }

    @Test
    void findEvents_changesAsked_selectsThemBesideTheListColumns() {
        // setup
        AuditEventQueryFilter withChanges = filter().withChanges(true).build();

        // execution
        findEvents(withChanges);

        // verifications
        assertThat(executedQuery()).containsPattern("SELECT .*targetName.*changes.* FROM");
    }

    @Test
    void findEvents_changesNotAsked_leavesThemOut() {
        // setup
        AuditEventQueryFilter plain = filter().build();

        // execution
        findEvents(plain);

        // verifications
        assertThat(executedQuery()).doesNotContain("changes");
    }

    @Test
    void findEvents_detailsNotAsked_leavesThemOut() {
        // setup
        AuditEventQueryFilter plain = filter().build();

        // execution
        findEvents(plain);

        // verifications
        assertThat(executedQuery()).doesNotContain("details");
    }

    @Test
    void findEventsByIds_controlCharacterAsTheId_keepsTheIdCondition() {
        answer();

        repository.findEventsByIds("tenant-1", List.of("\u0001"), FROM);

        assertThat(executedQuery()).contains(" AND id IN (");
    }

    @Test
    void countEventsBy_childrenOfAnEvent_countsThemPerParentWithoutInternalOnes() {
        // setup
        answer();
        AuditEventQueryFilter children = childrenOf("event-1");

        // execution
        repository.countEventsBy(AuditEventCountColumn.PARENT_EVENT_ID, children);

        // verifications
        assertThat(executedQuery())
                .startsWith("SELECT parentEventId, COUNT(*) as count FROM")
                .contains("(parentEventId IN ('event-1') AND parentEventId IS NOT NULL)")
                .containsPattern(HIDDEN_ACTIONS)
                .contains("GROUP BY parentEventId");
    }

    @Test
    void countEventsBy_failuresOfSeveralChains_countsThemPerChain() {
        // setup
        answer();
        AuditEventQueryFilter failures =
                filter().rootEventIds(List.of("event-1", "event-2")).outcomes(List.of("FAILURE", "REFUSED")).build();

        // execution
        repository.countEventsBy(AuditEventCountColumn.ROOT_EVENT_ID, failures);

        // verifications
        assertThat(executedQuery())
                .contains("(rootEventId IN ('event-1', 'event-2') AND rootEventId IS NOT NULL)")
                .contains("outcome IN ('FAILURE', 'REFUSED')")
                .contains("GROUP BY rootEventId");
    }

    @Test
    void countResultsByOutcome_severalActions_addsTheirResultsPerOutcome() {
        // setup
        answer();
        when(resultSet.getRowCount()).thenReturn(3);
        stubCount(0, "SUCCESS", "execution.end", 2);
        stubCount(1, "FAILURE", "execution.end", 1);
        stubCount(2, "FAILURE", "execution.expire", 3);

        // execution
        AuditEventResultCounts counts = repository.countResultsByOutcome(childrenOf("run-1", "sent-1"));

        // verifications
        assertThat(counts).isEqualTo(new AuditEventResultCounts(Map.of("SUCCESS", 2, "FAILURE", 4), 0));
        assertThat(executedQuery())
                .startsWith("SELECT outcome, action, COUNT(*) as count FROM")
                .contains("parentEventId IN ('run-1', 'sent-1')")
                .contains("GROUP BY outcome, action");
    }

    @ParameterizedTest
    @ValueSource(strings = {"script.run", "software.install", "device.delivery.run", "os_update.install"})
    void countResultsByOutcome_onlySent_isCountedAsSentAndNotAsSuccess(String action) {
        // setup
        answer();
        when(resultSet.getRowCount()).thenReturn(1);
        stubCount(0, "SUCCESS", action, 3);

        // execution
        AuditEventResultCounts counts = repository.countResultsByOutcome(childrenOf("message-1"));

        // verifications
        assertThat(counts).isEqualTo(new AuditEventResultCounts(Map.of(), 3));
    }

    @Test
    void countResultsByOutcome_autoUpdateTurnedOff_isLeftOut() {
        // setup
        answer();

        // execution
        repository.countResultsByOutcome(childrenOf("update-1"));

        // verifications
        assertThat(executedQuery()).contains("action != 'software.auto_update.disable'");
    }

    @Test
    void countResultsByOutcome_sendRefused_isCounted() {
        // setup
        answer();
        when(resultSet.getRowCount()).thenReturn(1);
        stubCount(0, "REFUSED", "software.install", 1);

        // execution
        AuditEventResultCounts counts = repository.countResultsByOutcome(childrenOf("run-1"));

        // verifications
        assertThat(counts).isEqualTo(new AuditEventResultCounts(Map.of("REFUSED", 1), 0));
    }

    @Test
    void countStatusChanges_severalChanges_addsThemUpByActionAndStatuses() {
        // setup
        answer();
        when(resultSet.getRowCount()).thenReturn(4);
        String archived = """
                {"statusId":{"before":"1","after":"2"},"statusKind":{"before":"RESOLVED","after":"ARCHIVED"}}""";
        stubStatusChange(0, "ticket.status.change", archived, "null", 3);
        stubStatusChange(1, "ticket.status.change", archived, """
                {"fromStatus":"Resolved","toStatus":"Archived"}""", 1);
        stubStatusChange(2, "device.status.change", """
                {"status":{"before":"MANAGED","after":"DELETED"}}""", "null", 2);
        stubStatusChange(3, "ticket.status.change", "null", """
                {"fromStatus":"Resolved","toStatus":"Resolved"}""", 1);

        // execution
        Map<String, Integer> statusChanges = repository.countStatusChanges(filter().build());

        // verifications
        assertThat(statusChanges).containsOnly(
                Map.entry("ticket.status.change: RESOLVED to ARCHIVED", 4),
                Map.entry("device.status.change: MANAGED to DELETED", 2),
                Map.entry("ticket.status.change: other", 1));
        assertThat(executedQuery()).contains("GROUP BY action, changes, details");
    }

    @ParameterizedTest
    @MethodSource("customStatusChanges")
    void countStatusChanges_customTicketStatus_isShownByItsName(String changes, String details, String expected) {
        // setup
        answer();
        when(resultSet.getRowCount()).thenReturn(1);
        stubStatusChange(0, "ticket.status.change", changes, details, 6);

        // execution
        Map<String, Integer> statusChanges = repository.countStatusChanges(filter().build());

        // verifications
        assertThat(statusChanges).containsOnly(Map.entry("ticket.status.change: " + expected, 6));
    }

    private static Stream<Arguments> customStatusChanges() {
        String bothCustom = """
                {"statusId":{"before":"3","after":"4"}}""";
        String toCustom = """
                {"statusId":{"before":"1","after":"3"},"statusKind":{"before":"TECH_REQUIRED","after":"CUSTOM"}}""";
        return Stream.of(
                Arguments.of(bothCustom, """
                        {"fromStatus":"Waiting for parts","toStatus":"On hold"}""", "Waiting for parts to On hold"),
                Arguments.of(toCustom, """
                        {"fromStatus":"Tech required","toStatus":"On hold"}""", "TECH_REQUIRED to On hold"),
                Arguments.of(bothCustom, """
                        {"toStatus":"On hold"}""", "CUSTOM to On hold"));
    }

    @Test
    void findDevicesWithResult_severalResultsOfOneDevice_returnsTheDeviceOnce() {
        // setup
        answer();
        when(resultSet.getRowCount()).thenReturn(2);
        when(resultSet.getString(0, 0)).thenReturn("machine-1");
        when(resultSet.getLong(0, 1)).thenReturn(2L);
        when(resultSet.getString(1, 0)).thenReturn("machine-2");
        when(resultSet.getLong(1, 1)).thenReturn(1L);

        // execution
        Set<String> devices = repository.findDevicesWithResult(childrenOf("event-1"));

        // verifications
        assertThat(devices).containsExactlyInAnyOrder("machine-1", "machine-2");
    }

    @Test
    void findDevicesWithResult_deviceThatOnlyGotTheRun_isLeftOut() {
        // setup
        answer();

        // execution
        repository.findDevicesWithResult(childrenOf("event-1"));

        // verifications
        assertThat(executedQuery())
                .contains("(action IN ('execution.end', 'execution.expire', 'device.delivery.end') AND action IS NOT NULL) "
                        + "OR (outcome IN ('FAILURE', 'REFUSED') AND outcome IS NOT NULL)")
                .contains("GROUP BY deviceId");
    }

    @Test
    void findEvents_customersNamed_findsOnlyTheirEvents() {
        // setup
        AuditEventQueryFilter ofOneCustomer = filter().organizationIds(List.of("org-b")).build();

        // execution
        findEvents(ofOneCustomer);

        // verifications
        assertThat(executedQuery()).contains("(organizationId IN ('org-b') AND organizationId IS NOT NULL)");
    }

    @Test
    void findEventsByIds_severalIds_asksForAsManyEvents() {
        // setup
        answer();

        // execution
        repository.findEventsByIds("tenant-1", List.of("event-1", "event-2"), FROM);

        // verifications
        assertThat(executedQuery()).contains("id IN ('event-1', 'event-2')").endsWith(" LIMIT 2");
    }

    @Test
    void findEventsByIds_internalActionsId_isNotFoundByItsId() {
        // setup
        answer();

        // execution
        repository.findEventsByIds("tenant-1", List.of("event-1"), FROM);

        // verifications
        assertThat(executedQuery()).containsPattern(HIDDEN_ACTIONS);
    }

    @Test
    void findEvents_targetExcluded_leavesOutOnlyItsEvents() {
        // setup
        AuditEventQueryFilter filter = filter().excludedTargetId("dialog-1").build();

        // execution
        findEvents(filter);

        // verifications
        assertThat(executedQuery()).contains(" AND targetId != 'dialog-1' ");
    }

    @Test
    void findDeviceResults_anyFilter_readsOnlyWhatTellsResultsApart() {
        // setup
        answer();

        // execution
        repository.findDeviceResults(filter().build());

        // verifications
        assertThat(executedQuery())
                .startsWith("SELECT parentEventId, deviceId, targetId, occurredAt FROM")
                .endsWith(" LIMIT 10000");
    }

    @Test
    void findDeviceResults_resultFound_readsItsParentDeviceTargetAndTime() {
        // setup
        answer();
        when(resultSet.getRowCount()).thenReturn(1);
        when(resultSet.getColumnCount()).thenReturn(4);
        when(resultSet.getColumnName(0)).thenReturn("parentEventId");
        when(resultSet.getColumnName(1)).thenReturn("deviceId");
        when(resultSet.getColumnName(2)).thenReturn("targetId");
        when(resultSet.getColumnName(3)).thenReturn("occurredAt");
        when(resultSet.getString(0, 0)).thenReturn("run-1");
        when(resultSet.getString(0, 1)).thenReturn("machine-1");
        when(resultSet.getString(0, 2)).thenReturn("script-run-1");
        when(resultSet.getLong(0, 3)).thenReturn(1_797_811_200_000L);

        // execution
        List<AuditEventProjection> found = repository.findDeviceResults(filter().build());

        // verifications
        AuditEventProjection expected = AuditEventProjection.builder()
                .parentEventId("run-1")
                .deviceId("machine-1")
                .targetId("script-run-1")
                .occurredAt(Instant.ofEpochMilli(1_797_811_200_000L))
                .actorRoles(List.of())
                .build();
        assertThat(found).containsExactly(expected);
    }

    @Test
    void countEvents_searchThatLooksLikeAnOptionClause_endsWithALimit() {
        answer();

        repository.countEvents(filter().search(search("option (x")).build());

        assertThat(executedQuery()).endsWith(" LIMIT 1");
    }

    @Test
    void findEvents_oldestFirstAfterAnEvent_asksForTheLaterEvents() {
        answer();
        KeysetCursor position = KeysetCursor.ofInstant("occurredAt", Sort.Direction.DESC, Instant.ofEpochMilli(5000),
                "event-1");

        repository.findEvents(filter().build(), OLDEST_FIRST, position, 21);

        assertThat(executedQuery()).contains("((occurredAt > 5000) OR (occurredAt = 5000 AND id > 'event-1'))");
    }

    @Test
    void findEvents_childrenOfSeveralEvents_asksForAllOfThem() {
        // setup
        answer();

        // execution
        findEvents(filter().parentEventIds(List.of("event-1", "event-2")).build());

        // verifications
        assertThat(executedQuery()).contains("(parentEventId IN ('event-1', 'event-2') AND parentEventId IS NOT NULL)");
    }

    @Test
    void findEvents_controlCharacterAsTheCorrelationId_keepsTheCondition() {
        findEvents(filter().correlationId("\u0001").build());

        assertThat(executedQuery()).contains("(correlationId = '\u0001' AND correlationId IS NOT NULL)");
    }

    @Test
    void findEvents_wordNullAsTheDevice_leavesOutEventsWithoutADevice() {
        findEvents(filter().deviceIds(List.of("null")).build());

        assertThat(executedQuery()).contains("(deviceId IN ('null') AND deviceId IS NOT NULL)");
    }

    @Test
    void findEvents_searchForTheWordNull_leavesOutEventsWithoutACorrelationId() {
        findEvents(filter().search(search("null")).build());

        assertThat(executedQuery()).contains("(correlationId = 'null' AND correlationId IS NOT NULL)");
    }

    @Test
    void findEvents_searchByAName_findsEventsStoredUnderThatDeviceName() {
        // setup
        AuditEventQueryFilter filter = filter().search(search("LAPTOP-OLD")).build();

        // execution
        findEvents(filter);

        // verifications
        assertThat(executedQuery()).contains(" OR (deviceName = 'LAPTOP-OLD' AND deviceName IS NOT NULL)");
    }

    @Test
    void findEvents_searchByAnIpAddress_findsWhatWasDoneFromIt() {
        // setup
        AuditEventQueryFilter filter = filter().search(search("198.51.100.77")).build();

        // execution
        findEvents(filter);

        // verifications
        assertThat(executedQuery()).contains(" OR (sourceIp = '198.51.100.77' AND sourceIp IS NOT NULL)");
    }

    @Test
    void findEvents_searchByAnError_findsWhatFailedWithIt() {
        // setup
        AuditEventQueryFilter filter = filter().search(search("0x80070643")).build();

        // execution
        findEvents(filter);

        // verifications
        assertThat(executedQuery()).contains(" OR (TEXT_MATCH(reasonWords, '0x80070643') AND reason IS NOT NULL)");
    }

    @Test
    void findEvents_searchByAnId_findsWhatWasDoneToThatRecord() {
        // setup
        AuditEventQueryFilter filter = filter().search(search("ticket-1")).build();

        // execution
        findEvents(filter);

        // verifications
        assertThat(executedQuery()).contains(" OR (targetId = 'ticket-1' AND targetId IS NOT NULL)");
    }

    @Test
    void findEvents_searchByAName_findsEventsThatHaveItInTheirDetailsOrChanges() {
        // setup
        AuditEventQueryFilter filter = filter().search(search("anna")).build();

        // execution
        findEvents(filter);

        // verifications
        assertThat(executedQuery())
                .contains(" OR (TEXT_MATCH(detailsWords, 'anna') AND details IS NOT NULL)")
                .contains(" OR (TEXT_MATCH(changesWords, 'anna') AND changes IS NOT NULL)");
    }

    @Test
    void findEvents_deviceAsTheFilter_findsEventsThatHaveItOnlyInTheirDetailsOrChanges() {
        // setup
        AuditEventQueryFilter filter = filter().deviceIds(List.of("5a1e-01")).build();

        // execution
        findEvents(filter);

        // verifications
        assertThat(executedQuery()).contains("((deviceId IN ('5a1e-01') AND deviceId IS NOT NULL)"
                + " OR (TEXT_MATCH(detailsWords, '\"5a1e 01\"') AND details IS NOT NULL)"
                + " OR (TEXT_MATCH(changesWords, '\"5a1e 01\"') AND changes IS NOT NULL))");
    }

    @Test
    void findEvents_searchByADevicesName_findsEventsThatHaveItOnlyInTheirDetails() {
        // setup
        AuditEventSearch search = AuditEventSearch.builder().text("laptop").deviceIds(List.of("5a1e-01")).build();
        AuditEventQueryFilter filter = filter().search(search).build();

        // execution
        findEvents(filter);

        // verifications
        assertThat(executedQuery())
                .contains(" OR (deviceId IN ('5a1e-01') AND deviceId IS NOT NULL)")
                .contains(" OR (TEXT_MATCH(detailsWords, '\"5a1e 01\"') AND details IS NOT NULL)");
    }

    @Test
    void findEvents_searchByAUsersName_findsTheirEventsStoredUnderAnotherName() {
        // setup
        AuditEventSearch search = AuditEventSearch.builder().text("anna smith").userIds(List.of("user-1")).build();
        AuditEventQueryFilter filter = filter().search(search).build();

        // execution
        findEvents(filter);

        // verifications
        assertThat(executedQuery())
                .contains(" OR (actorId IN ('user-1') AND actorId IS NOT NULL)"
                        + " OR (onBehalfOfId IN ('user-1') AND onBehalfOfId IS NOT NULL)"
                        + " OR (approverId IN ('user-1') AND approverId IS NOT NULL)"
                        + " OR (targetId IN ('user-1') AND targetId IS NOT NULL)");
    }

    @ParameterizedTest
    @CsvSource({"100, true", "101, false"})
    void findEvents_manyDevices_searchesTheDetailsForAtMostOneHundred(int devices, boolean detailsSearched) {
        // setup
        List<String> deviceIds = IntStream.range(0, devices).mapToObj(number -> "device-" + number).toList();
        AuditEventQueryFilter filter = filter().deviceIds(deviceIds).build();

        // execution
        findEvents(filter);

        // verifications
        String query = executedQuery();
        assertThat(query).contains("'device-" + (devices - 1) + "'");
        assertThat(query.contains("detailsWords")).isEqualTo(detailsSearched);
    }

    @Test
    void findEvents_searchWithoutLettersAndDigits_asksForNoWords() {
        findEvents(filter().search(search("*")).build());

        assertThat(executedQuery()).doesNotContain("TEXT_MATCH");
    }

    @Test
    void findEvents_withoutMessagesToAssistant_leavesThemOut() {
        // setup
        String messages = "(action IN ('ai.dialog.create', 'ai.message.create') AND action IS NOT NULL)"
                + " AND (TEXT_MATCH(detailsWords, 'admin') AND details IS NOT NULL)";
        AuditEventSearch search =
                AuditEventSearch.builder().text("simon").withoutMessagesToAssistant(true).build();
        AuditEventQueryFilter filter = filter().search(search).build();

        // execution
        findEvents(filter);

        // verifications
        assertThat(executedQuery())
                .contains("((TEXT_MATCH(targetNameWords, 'simon*') AND targetName IS NOT NULL) AND NOT (" + messages
                        + "))")
                .contains("((TEXT_MATCH(detailsWords, 'simon') AND details IS NOT NULL) AND NOT (" + messages + "))")
                .contains(" OR (TEXT_MATCH(actorEmailWords, 'simon*') AND actorEmail IS NOT NULL) OR ");
    }

    @Test
    void findEvents_withMessagesToAssistant_leavesNoneOut() {
        // setup
        AuditEventQueryFilter filter = filter().search(search("simon")).build();

        // execution
        findEvents(filter);

        // verifications
        assertThat(executedQuery()).contains("targetNameWords").doesNotContain("AND NOT (");
    }

    @Test
    void findEvents_rolesWithoutAValue_readAsNoRoles() {
        answer();
        when(resultSet.getRowCount()).thenReturn(1);
        when(resultSet.getColumnCount()).thenReturn(2);
        when(resultSet.getColumnName(0)).thenReturn("actorRoles");
        when(resultSet.getColumnName(1)).thenReturn("occurredAt");
        when(resultSet.getString(0, 0)).thenReturn("[\"null\"]");
        when(resultSet.getLong(0, 1)).thenReturn(5000L);

        assertThat(repository.findEvents(filter().build(), NEWEST_FIRST, null, 21))
                .extracting(AuditEventProjection::getActorRoles)
                .containsExactly(List.of());
    }

    private void findEvents(AuditEventQueryFilter filter) {
        answer();
        repository.findEvents(filter, NEWEST_FIRST, null, 21);
    }

    private void answer() {
        when(connection.execute(queryCaptor.capture())).thenReturn(resultSetGroup);
        when(resultSetGroup.getResultSet(0)).thenReturn(resultSet);
    }

    private void stubCount(int rowIndex, String outcome, String action, long count) {
        when(resultSet.getString(rowIndex, 0)).thenReturn(outcome);
        when(resultSet.getString(rowIndex, 1)).thenReturn(action);
        when(resultSet.getLong(rowIndex, 2)).thenReturn(count);
    }

    private void stubStatusChange(int rowIndex, String action, String changes, String details, long count) {
        when(resultSet.getString(rowIndex, 0)).thenReturn(action);
        when(resultSet.getString(rowIndex, 1)).thenReturn(changes);
        when(resultSet.getString(rowIndex, 2)).thenReturn(details);
        when(resultSet.getLong(rowIndex, 3)).thenReturn(count);
    }

    private String executedQuery() {
        verify(connection).execute(queryCaptor.getValue());
        return queryCaptor.getValue();
    }

    private static AuditEventQueryFilter childrenOf(String... parentEventIds) {
        return filter().parentEventIds(List.of(parentEventIds)).build();
    }

    private static AuditEventQueryFilter.AuditEventQueryFilterBuilder filter() {
        return AuditEventQueryFilter.builder().tenantId("tenant-1").occurredFrom(FROM);
    }

    private static AuditEventSearch search(String text) {
        return AuditEventSearch.builder().text(text).deviceIds(List.of()).build();
    }
}
