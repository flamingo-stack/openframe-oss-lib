package com.openframe.data.pinot.repository;

import com.openframe.data.pinot.model.AuditEventColumn;
import com.openframe.data.pinot.model.AuditEventQueryFilter;
import org.apache.pinot.client.Connection;
import org.apache.pinot.client.ResultSet;
import org.apache.pinot.client.ResultSetGroup;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.verify;

@ExtendWith(MockitoExtension.class)
class PinotAuditSignInsRepositoryTest {

    private static final String TENANT_ID = "tenant-1";
    private static final String NEWEST_FIRST = "DESC";
    private static final Instant A_YEAR_AGO = Instant.ofEpochMilli(1000);

    @Mock private Connection connection;
    @Mock private ResultSetGroup resultSetGroup;
    @Mock private ResultSet resultSet;

    @Captor private ArgumentCaptor<String> queryCaptor;

    private PinotClientAuditEventRepository repository;

    @BeforeEach
    void setUp() {
        repository = new PinotClientAuditEventRepository(connection, "audit_events", "audit_sign_ins");
        lenient().when(connection.execute(anyString())).thenReturn(resultSetGroup);
        lenient().when(resultSetGroup.getResultSetCount()).thenReturn(1);
        lenient().when(resultSetGroup.getResultSet(0)).thenReturn(resultSet);
    }

    @ParameterizedTest
    @CsvSource({"true, audit_sign_ins", "false, audit_events"})
    void findEvents_signInsOnlyOrNot_readFromItsTable(boolean signInsOnly, String table) {
        // setup
        AuditEventQueryFilter filter = filterOf(signInsOnly);

        // execution
        repository.findEvents(filter, NEWEST_FIRST, null, 21);

        // verifications
        assertThat(executedQuery()).contains(" FROM \"" + table + "\" ").contains("'" + TENANT_ID + "'");
    }

    @ParameterizedTest
    @CsvSource({"true, audit_sign_ins", "false, audit_events"})
    void countEventsBy_signInsOnlyOrNot_countedInItsTable(boolean signInsOnly, String table) {
        // setup
        AuditEventQueryFilter filter = filterOf(signInsOnly);

        // execution
        repository.countEventsBy(AuditEventColumn.OUTCOME, filter);

        // verifications
        assertThat(executedQuery()).contains(" FROM \"" + table + "\" ");
    }

    @ParameterizedTest
    @CsvSource({"true, audit_sign_ins", "false, audit_events"})
    void countEvents_signInsOnlyOrNot_countedInItsTable(boolean signInsOnly, String table) {
        // setup
        AuditEventQueryFilter filter = filterOf(signInsOnly);

        // execution
        repository.countEvents(filter);

        // verifications
        assertThat(executedQuery()).contains(" FROM \"" + table + "\" ");
    }

    @Test
    void findSignIn_id_askedInTheSignInsTableForThatMspFromTheGivenTime() {
        // setup
        String eventId = "event-1";

        // execution
        repository.findSignIn(TENANT_ID, eventId, A_YEAR_AGO);

        // verifications
        assertThat(executedQuery())
                .contains(" FROM \"audit_sign_ins\" ")
                .contains("'" + TENANT_ID + "'")
                .contains("(id = 'event-1' AND id IS NOT NULL)")
                .contains("occurredAt >= 1000")
                .contains("details")
                .contains("action NOT IN");
    }

    @Test
    void findEvent_id_stillAskedInTheAuditEventsTable() {
        // setup
        String eventId = "event-1";

        // execution
        repository.findEvent(TENANT_ID, eventId, A_YEAR_AGO);

        // verifications
        assertThat(executedQuery()).contains(" FROM \"audit_events\" ");
    }

    private String executedQuery() {
        verify(connection).execute(queryCaptor.capture());
        return queryCaptor.getValue();
    }

    private static AuditEventQueryFilter filterOf(boolean signInsOnly) {
        return AuditEventQueryFilter.builder()
                .tenantId(TENANT_ID)
                .occurredFrom(A_YEAR_AGO)
                .actions(List.of("auth.login"))
                .signInsOnly(signInsOnly)
                .build();
    }
}
