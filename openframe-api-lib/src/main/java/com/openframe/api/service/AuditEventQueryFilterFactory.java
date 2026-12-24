package com.openframe.api.service;

import com.openframe.security.access.CallerCustomers;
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

    static final Duration SEARCHABLE_PERIOD = Duration.ofDays(92);

    private final MachineRepository machineRepository;
    private final TenantIdProvider tenantIdProvider;
    private final AuditEventViewMapper mapper;
    private final AuditClock clock;
    private final AuditSignInsTable auditSignInsTable;

    public AuditEventQueryFilter create(AuditEventFilterCriteria criteria) {
        String tenantId = tenantIdProvider.getTenantId();
        Instant occurredFrom = latestOf(criteria.getOccurredFrom(), searchableFrom());
        AuditEventSearch search = hasText(criteria.getSearch()) ? searchOf(tenantId, criteria.getSearch().strip()) : null;
        return withinCallerCustomers(mapper.toQueryFilter(criteria, tenantId, occurredFrom, search));
    }

    /**
     * {@code filter} narrowed to the caller's customers when the caller is limited to some (design doc #55,
     * section 5): only those customers' events, never the events without a customer. Unchanged otherwise.
     */
    public static AuditEventQueryFilter withinCallerCustomers(AuditEventQueryFilter filter) {
        if (CallerCustomers.restriction().isEmpty()) {
            return filter;
        }
        return filter.toBuilder()
                .organizationIds(CallerCustomers.narrow(filter.getOrganizationIds()))
                .withoutOrganization(false)
                .build();
    }

    /** Whether the caller may see an event of {@code organizationId}: always when not limited, else only its own. */
    public static boolean isWithinCallerCustomers(String organizationId) {
        return CallerCustomers.restriction()
                .map(allowed -> organizationId != null && allowed.contains(organizationId))
                .orElse(true);
    }

    public Instant searchableFrom() {
        return clock.now().minus(SEARCHABLE_PERIOD);
    }

    public boolean readsSignInsTable() {
        throw new UnsupportedOperationException("readsSignInsTable");
    }

    public Instant signInsSearchableFrom() {
        throw new UnsupportedOperationException("signInsSearchableFrom");
    }

    private static Instant latestOf(Instant requested, Instant searchable) {
        return requested != null && requested.isAfter(searchable) ? requested : searchable;
    }

    private AuditEventSearch searchOf(String tenantId, String text) {
        List<String> deviceIds = machineRepository.findMachineIdsByName(tenantId, text);
        return AuditEventSearch.builder().text(text).deviceIds(deviceIds).build();
    }
}
