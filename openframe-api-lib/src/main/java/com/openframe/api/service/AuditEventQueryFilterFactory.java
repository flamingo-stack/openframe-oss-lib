package com.openframe.api.service;

import com.openframe.api.dto.audit.AuditEventFilterCriteria;
import com.openframe.api.mapper.AuditEventViewMapper;
import com.openframe.data.pinot.model.AuditEventQueryFilter;
import com.openframe.data.pinot.model.AuditEventSearch;
import com.openframe.data.repository.device.MachineRepository;
import com.openframe.data.service.AuditClock;
import com.openframe.data.service.TenantIdProvider;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.Instant;
import java.util.List;

import static org.springframework.util.StringUtils.hasText;

@Component
@RequiredArgsConstructor
@ConditionalOnProperty(name = "pinot.tables.audit-events.name")
public class AuditEventQueryFilterFactory {

    private static final Duration SEARCHABLE_PERIOD = Duration.ofDays(92);

    private final MachineRepository machineRepository;
    private final TenantIdProvider tenantIdProvider;
    private final AuditEventViewMapper mapper;
    private final AuditClock clock;

    public AuditEventQueryFilter create(AuditEventFilterCriteria criteria) {
        String tenantId = tenantIdProvider.getTenantId();
        Instant occurredFrom = latestOf(criteria.getOccurredFrom(), searchableFrom());
        AuditEventSearch search = hasText(criteria.getSearch()) ? searchOf(tenantId, criteria.getSearch().strip()) : null;
        return mapper.toQueryFilter(criteria, tenantId, occurredFrom, search);
    }

    public Instant searchableFrom() {
        return clock.now().minus(SEARCHABLE_PERIOD);
    }

    private static Instant latestOf(Instant requested, Instant searchable) {
        return requested != null && requested.isAfter(searchable) ? requested : searchable;
    }

    private AuditEventSearch searchOf(String tenantId, String text) {
        List<String> deviceIds = machineRepository.findMachineIdsByName(tenantId, text);
        return AuditEventSearch.builder().text(text).deviceIds(deviceIds).build();
    }
}
