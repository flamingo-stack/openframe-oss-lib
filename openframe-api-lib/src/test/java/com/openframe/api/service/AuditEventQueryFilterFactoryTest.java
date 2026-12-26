package com.openframe.api.service;

import com.openframe.api.dto.audit.AuditEventFilterCriteria;
import com.openframe.api.mapper.AuditEventViewMapper;
import com.openframe.data.pinot.model.AuditEventSearch;
import com.openframe.data.repository.device.MachineRepository;
import com.openframe.data.service.AuditClock;
import com.openframe.data.service.TenantIdProvider;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Instant;
import java.util.List;

import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class AuditEventQueryFilterFactoryTest {

    private static final Instant NOW = Instant.parse("2026-12-01T10:00:00Z");
    private static final Instant THREE_MONTHS_AGO = Instant.parse("2026-08-31T10:00:00Z");

    @Mock private MachineRepository machineRepository;
    @Mock private TenantIdProvider tenantIdProvider;
    @Mock private AuditEventViewMapper mapper;
    @Mock private AuditClock clock;
    @InjectMocks private AuditEventQueryFilterFactory factory;

    @ParameterizedTest
    @CsvSource({
            "2026-08-31T09:59:59.999Z, 2026-08-31T10:00:00Z",
            "2026-08-31T10:00:00.001Z, 2026-08-31T10:00:00.001Z"})
    void create_requestedStart_isNeverBeforeThreeMonthsAgo(Instant requested, Instant expected) {
        AuditEventFilterCriteria criteria = AuditEventFilterCriteria.builder().occurredFrom(requested).build();

        create(criteria);

        verify(mapper).toQueryFilter(criteria, "tenant-1", expected, null);
    }

    @Test
    void create_spacesAroundTheSearch_areDropped() {
        AuditEventFilterCriteria criteria = AuditEventFilterCriteria.builder().search(" printer\n").build();
        AuditEventSearch search = searchMatchingNames("printer");

        create(criteria);

        verify(mapper).toQueryFilter(criteria, "tenant-1", THREE_MONTHS_AGO, search);
    }

    @Test
    void create_controlCharacterAsTheSearch_isSearchedForAndNotDropped() {
        AuditEventFilterCriteria criteria = AuditEventFilterCriteria.builder().search("\u0001").build();
        AuditEventSearch search = searchMatchingNames("\u0001");

        create(criteria);

        verify(mapper).toQueryFilter(criteria, "tenant-1", THREE_MONTHS_AGO, search);
    }

    @Test
    void create_searchWithoutMingoChatTitles_passesItOn() {
        // setup
        AuditEventFilterCriteria criteria =
                AuditEventFilterCriteria.builder().search("simon").withoutMingoChatTitles(true).build();
        AuditEventSearch search =
                AuditEventSearch.builder().text("simon").deviceIds(List.of()).withoutMingoChatTitles(true).build();
        when(machineRepository.findMachineIdsByName("tenant-1", "simon")).thenReturn(List.of());

        // execution
        create(criteria);

        // verifications
        verify(mapper).toQueryFilter(criteria, "tenant-1", THREE_MONTHS_AGO, search);
    }

    private AuditEventSearch searchMatchingNames(String text) {
        when(machineRepository.findMachineIdsByName("tenant-1", text)).thenReturn(List.of("device-1"));
        return AuditEventSearch.builder().text(text).deviceIds(List.of("device-1")).build();
    }

    private void create(AuditEventFilterCriteria criteria) {
        when(clock.now()).thenReturn(NOW);
        when(tenantIdProvider.getTenantId()).thenReturn("tenant-1");
        factory.create(criteria);
    }
}
