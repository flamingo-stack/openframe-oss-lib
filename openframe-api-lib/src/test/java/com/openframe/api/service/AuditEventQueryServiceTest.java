package com.openframe.api.service;

import com.openframe.api.dto.audit.AuditEventDetails;
import com.openframe.api.mapper.AuditEventViewMapper;
import com.github.f4b6a3.ulid.UlidCreator;
import com.openframe.core.exception.ErrorCode;
import com.openframe.core.exception.NotFoundException;
import com.openframe.data.pinot.repository.PinotAuditEventRepository;
import com.openframe.data.service.TenantIdProvider;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Instant;
import java.util.Optional;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class AuditEventQueryServiceTest {

    private static final Instant FROM = Instant.parse("2026-09-02T10:00:00Z");

    @Mock private PinotAuditEventRepository auditEventRepository;
    @Mock private AuditEventQueryFilterFactory filterFactory;
    @Mock private TenantIdProvider tenantIdProvider;
    @Mock private AuditEventViewMapper mapper;
    @Mock private ApiAudit apiAudit;
    @Captor private ArgumentCaptor<Supplier<AuditEventDetails>> workCaptor;
    @InjectMocks private AuditEventQueryService service;

    @Test
    void viewEvent_notThere_refusesTheAuditedWorkAsNotFound() {
        refusedAsNotFound();
        when(tenantIdProvider.getTenantId()).thenReturn("tenant-1");
        when(filterFactory.searchableFrom()).thenReturn(FROM);
        when(auditEventRepository.findEvent("tenant-1", "event-1", FROM)).thenReturn(Optional.empty());

        service.viewEvent("event-1");

        verify(apiAudit).openAuditEvent(eq("event-1"), workCaptor.capture());
        assertThatThrownBy(workCaptor.getValue()::get)
                .isExactlyInstanceOf(NotFoundException.class)
                .hasMessage("Audit event not found: event-1");
    }

    @Test
    void openEvent_idFromBeforeTheSearchablePeriod_refusesAsArchived() {
        String eventId = UlidCreator.getUlid(FROM.minusMillis(1).toEpochMilli()).toString();
        notStored(eventId);

        service.openEvent(eventId);

        verify(apiAudit).openAuditEvent(eq(eventId), workCaptor.capture());
        assertThatThrownBy(workCaptor.getValue()::get)
                .isExactlyInstanceOf(NotFoundException.class)
                .hasMessage("Audit event is older than 92 days and is in the archive: " + eventId)
                .extracting(e -> ((NotFoundException) e).getErrorCode())
                .isEqualTo(ErrorCode.AUDIT_EVENT_ARCHIVED);
    }

    @Test
    void openEvent_idFromTheStartOfTheSearchablePeriod_refusesAsNotFound() {
        String eventId = UlidCreator.getUlid(FROM.toEpochMilli()).toString();
        notStored(eventId);

        service.openEvent(eventId);

        verify(apiAudit).openAuditEvent(eq(eventId), workCaptor.capture());
        assertThatThrownBy(workCaptor.getValue()::get)
                .isExactlyInstanceOf(NotFoundException.class)
                .hasMessage("Audit event not found: " + eventId);
    }

    @Test
    void viewEvent_notFound_answersNothing() {
        refusedAsNotFound();

        assertThat(service.viewEvent("event-1")).isEmpty();
    }

    private void notStored(String eventId) {
        when(tenantIdProvider.getTenantId()).thenReturn("tenant-1");
        when(filterFactory.searchableFrom()).thenReturn(FROM);
        when(auditEventRepository.findEvent("tenant-1", eventId, FROM)).thenReturn(Optional.empty());
    }

    private void refusedAsNotFound() {
        when(apiAudit.openAuditEvent(eq("event-1"), any()))
                .thenThrow(new NotFoundException("Audit event not found: event-1"));
    }
}
