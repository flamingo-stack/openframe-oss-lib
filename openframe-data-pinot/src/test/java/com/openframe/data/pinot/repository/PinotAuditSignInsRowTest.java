package com.openframe.data.pinot.repository;

import com.openframe.data.pinot.model.AuditEventProjection;
import org.apache.pinot.client.Connection;
import org.apache.pinot.client.ResultSet;
import org.apache.pinot.client.ResultSetGroup;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Instant;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class PinotAuditSignInsRowTest {

    private static final String TENANT_ID = "tenant-1";
    private static final String EVENT_ID = "event-1";
    private static final Instant A_YEAR_AGO = Instant.ofEpochMilli(1000);

    @Mock private Connection connection;
    @Mock private ResultSetGroup resultSetGroup;
    @Mock private ResultSet resultSet;

    private PinotClientAuditEventRepository repository;

    @BeforeEach
    void setUp() {
        repository = new PinotClientAuditEventRepository(connection, "audit_events", "audit_sign_ins");
    }

    @Test
    void findSignIn_rowInTheSignInsTable_returned() {
        // setup
        stubRowIn("audit_sign_ins");

        // execution
        Optional<AuditEventProjection> event = repository.findSignIn(TENANT_ID, EVENT_ID, A_YEAR_AGO);

        // verifications
        assertThat(event).map(AuditEventProjection::getId).contains(EVENT_ID);
    }

    @Test
    void findEvent_rowInTheAuditEventsTable_returned() {
        // setup
        stubRowIn("audit_events");

        // execution
        Optional<AuditEventProjection> event = repository.findEvent(TENANT_ID, EVENT_ID, A_YEAR_AGO);

        // verifications
        assertThat(event).map(AuditEventProjection::getId).contains(EVENT_ID);
    }

    private void stubRowIn(String table) {
        when(connection.execute(contains(" FROM \"" + table + "\" "))).thenReturn(resultSetGroup);
        when(resultSetGroup.getResultSet(0)).thenReturn(resultSet);
        when(resultSet.getRowCount()).thenReturn(1);
        when(resultSet.getColumnCount()).thenReturn(2);
        when(resultSet.getColumnName(0)).thenReturn("id");
        when(resultSet.getColumnName(1)).thenReturn("occurredAt");
        when(resultSet.getString(0, 0)).thenReturn(EVENT_ID);
        when(resultSet.getLong(0, 1)).thenReturn(2000L);
    }
}
