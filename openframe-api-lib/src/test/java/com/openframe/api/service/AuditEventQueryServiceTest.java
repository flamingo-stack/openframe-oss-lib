package com.openframe.api.service;

import com.openframe.api.mapper.AuditEventViewMapper;
import com.openframe.core.exception.NotFoundException;
import com.openframe.data.pinot.repository.PinotAuditEventRepository;
import com.openframe.data.service.TenantIdProvider;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Instant;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class AuditEventQueryServiceTest {

    private static final Instant FROM = Instant.parse("2026-09-02T10:00:00Z");

    @Mock private PinotAuditEventRepository auditEventRepository;
    @Mock private AuditEventQueryFilterFactory filterFactory;
    @Mock private TenantIdProvider tenantIdProvider;
    @Mock private AuditEventViewMapper mapper;
    @InjectMocks private AuditEventQueryService service;

    @Test
    void getEvent_notThere_isRefusedAsNotFound() {
        when(tenantIdProvider.getTenantId()).thenReturn("tenant-1");
        when(filterFactory.searchableFrom()).thenReturn(FROM);
        when(auditEventRepository.findEvent("tenant-1", "event-1", FROM)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.getEvent("event-1"))
                .isExactlyInstanceOf(NotFoundException.class)
                .hasMessage("Audit event not found: event-1");
    }
}
