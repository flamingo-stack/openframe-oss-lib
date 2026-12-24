package com.openframe.api.service;

import com.github.f4b6a3.ulid.UlidCreator;
import com.openframe.api.dto.audit.AuditEventDetails;
import com.openframe.api.mapper.AuditEventViewMapper;
import com.openframe.core.exception.NotFoundException;
import com.openframe.data.pinot.model.AuditEventProjection;
import com.openframe.data.pinot.repository.PinotAuditEventRepository;
import com.openframe.data.service.TenantIdProvider;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Instant;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

@ExtendWith(MockitoExtension.class)
class AuditEventQueryServiceSignInsTest {

    private static final String TENANT_ID = "tenant-1";
    private static final Instant NINETY_TWO_DAYS_AGO = Instant.parse("2026-08-31T10:00:00Z");
    private static final Instant A_YEAR_AGO = Instant.parse("2025-12-01T10:00:00Z");
    private static final String OLD_EVENT_ID =
            UlidCreator.getUlid(Instant.parse("2026-03-01T10:00:00Z").toEpochMilli()).toString();

    @Mock private PinotAuditEventRepository auditEventRepository;
    @Mock private AuditEventQueryFilterFactory filterFactory;
    @Mock private TenantIdProvider tenantIdProvider;
    @Mock private AuditEventViewMapper mapper;
    @Mock private AuditEventProjection stored;
    @Mock private AuditEventDetails details;

    @InjectMocks private AuditEventQueryService service;

    @Test
    void openEvent_signInOlderThanTheAuditTable_foundInTheSignInsTable() {
        // setup
        stubPeriods(true);
        stubAuditTable(Optional.empty());
        lenient().when(auditEventRepository.findSignIn(TENANT_ID, OLD_EVENT_ID, A_YEAR_AGO))
                .thenReturn(Optional.of(stored));
        lenient().when(mapper.toDetails(stored)).thenReturn(details);

        // execution
        Optional<AuditEventDetails> opened = service.viewEvent(OLD_EVENT_ID);

        // verifications
        assertThat(opened).containsSame(details);
    }

    @Test
    void openEvent_foundInTheAuditTable_signInsTableNotAsked() {
        // setup
        stubPeriods(true);
        stubAuditTable(Optional.of(stored));
        lenient().when(mapper.toDetails(stored)).thenReturn(details);

        // execution
        AuditEventDetails opened = service.openEvent(OLD_EVENT_ID);

        // verifications
        assertThat(opened).isSameAs(details);
        verify(auditEventRepository, never()).findSignIn(anyString(), anyString(), any(Instant.class));
    }

    @Test
    void openEvent_signInsTableNotRead_neverAskedAndArchivedAnswered() {
        // setup
        stubPeriods(false);
        stubAuditTable(Optional.empty());

        // execution
        assertThatThrownBy(() -> service.openEvent(OLD_EVENT_ID))
                .isExactlyInstanceOf(NotFoundException.class)
                .hasMessage("Audit event is older than 92 days and is in the archive: " + OLD_EVENT_ID);

        // verifications
        verify(auditEventRepository, never()).findSignIn(anyString(), anyString(), any(Instant.class));
    }

    @Test
    void openEvent_inNeitherTable_archivedAnswered() {
        // setup
        stubPeriods(true);
        stubAuditTable(Optional.empty());
        lenient().when(auditEventRepository.findSignIn(TENANT_ID, OLD_EVENT_ID, A_YEAR_AGO))
                .thenReturn(Optional.empty());

        // execution
        assertThatThrownBy(() -> service.openEvent(OLD_EVENT_ID))
                .isExactlyInstanceOf(NotFoundException.class)
                .hasMessage("Audit event is older than 92 days and is in the archive: " + OLD_EVENT_ID);

        // verifications
        verify(auditEventRepository).findSignIn(TENANT_ID, OLD_EVENT_ID, A_YEAR_AGO);
    }

    private void stubPeriods(boolean signInsTableRead) {
        lenient().when(tenantIdProvider.getTenantId()).thenReturn(TENANT_ID);
        lenient().when(filterFactory.searchableFrom()).thenReturn(NINETY_TWO_DAYS_AGO);
        lenient().when(filterFactory.readsSignInsTable()).thenReturn(signInsTableRead);
        lenient().when(filterFactory.signInsSearchableFrom()).thenReturn(A_YEAR_AGO);
    }

    private void stubAuditTable(Optional<AuditEventProjection> found) {
        lenient().when(auditEventRepository.findEvent(TENANT_ID, OLD_EVENT_ID, NINETY_TWO_DAYS_AGO)).thenReturn(found);
    }
}
