package com.openframe.data.pinot.repository;

import com.openframe.data.pinot.model.AuditEventProjection;
import com.openframe.data.pinot.model.AuditEventQueryFilter;
import com.openframe.data.pinot.model.AuditEventSearch;
import com.openframe.data.repository.cursor.KeysetCursor;
import org.apache.pinot.client.Connection;
import org.apache.pinot.client.ResultSet;
import org.apache.pinot.client.ResultSetGroup;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.Sort;

import java.time.Instant;
import java.util.List;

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
    void findEvents_detailsNotAsked_leavesThemOut() {
        // setup
        AuditEventQueryFilter plain = filter().build();

        // execution
        findEvents(plain);

        // verifications
        assertThat(executedQuery()).doesNotContain("details");
    }

    @Test
    void findEvent_internalActionsId_isNotFoundByItsId() {
        answer();

        repository.findEvent("tenant-1", "event-1", FROM);

        assertThat(executedQuery()).containsPattern(HIDDEN_ACTIONS);
    }

    @Test
    void findEvent_controlCharacterAsTheId_keepsTheIdCondition() {
        answer();

        repository.findEvent("tenant-1", "\u0001", FROM);

        assertThat(executedQuery()).contains("(id = '\u0001' AND id IS NOT NULL)");
    }

    @Test
    void countChildren_internalChild_isNotCounted() {
        answer();

        repository.countChildren("tenant-1", List.of("event-1"), FROM);

        assertThat(executedQuery()).containsPattern(HIDDEN_ACTIONS);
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
    void findEvents_searchWithoutLettersAndDigits_asksForNoWords() {
        findEvents(filter().search(search("*")).build());

        assertThat(executedQuery()).doesNotContain("TEXT_MATCH");
    }

    @Test
    void findEvents_searchWithoutMingoChatTitles_skipsWhatTechniciansWroteToMingo() {
        // setup
        AuditEventSearch search =
                AuditEventSearch.builder().text("simon").deviceIds(List.of()).withoutMingoChatTitles(true).build();
        AuditEventQueryFilter filter = filter().search(search).build();

        // execution
        findEvents(filter);

        // verifications
        assertThat(executedQuery())
                .contains("((TEXT_MATCH(targetNameWords, 'simon*') AND targetName IS NOT NULL)"
                        + " AND (action NOT IN ('ai.dialog.create', 'ai.message.create')"
                        + " OR (actorType IN ('END_USER') AND actorType IS NOT NULL)))")
                .contains(" OR (TEXT_MATCH(actorEmailWords, 'simon*') AND actorEmail IS NOT NULL) OR ");
    }

    @Test
    void findEvents_searchWithChatTitles_findsChatsByTheirTitle() {
        // setup
        AuditEventQueryFilter filter = filter().search(search("simon")).build();

        // execution
        findEvents(filter);

        // verifications
        assertThat(executedQuery()).contains("targetNameWords").doesNotContain("ai.message.create");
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

    private String executedQuery() {
        verify(connection).execute(queryCaptor.getValue());
        return queryCaptor.getValue();
    }

    private static AuditEventQueryFilter.AuditEventQueryFilterBuilder filter() {
        return AuditEventQueryFilter.builder().tenantId("tenant-1").occurredFrom(FROM);
    }

    private static AuditEventSearch search(String text) {
        return AuditEventSearch.builder().text(text).deviceIds(List.of()).build();
    }
}
