package com.openframe.api.service;

import com.openframe.api.dto.audit.AuditEventFilterCriteria;
import com.openframe.api.mapper.AuditEventViewMapper;
import com.openframe.data.document.audit.AuditAction;
import com.openframe.audit.targets.AuditPersonIds;
import com.openframe.data.document.audit.AuditTargetType;
import com.openframe.data.pinot.model.AuditEventQueryFilter;
import com.openframe.data.pinot.model.AuditEventSearch;
import com.openframe.data.repository.device.MachineRepository;
import com.openframe.data.service.AuditClock;
import com.openframe.data.service.TenantIdProvider;
import com.openframe.security.access.CallerCustomers;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.stream.Stream;

import static org.springframework.util.CollectionUtils.isEmpty;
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
    private final ObjectProvider<AuditPersonIds> personIds;
    private final AuditSignInsTable auditSignInsTable;

    public AuditEventQueryFilter create(AuditEventFilterCriteria criteria) {
        String tenantId = tenantIdProvider.getTenantId();
        boolean signInsOnly = asksForSignInsOnly(criteria) && readsSignInsTable();
        Instant searchable = signInsOnly ? signInsSearchableFrom() : searchableFrom();
        Instant occurredFrom = latestOf(criteria.getOccurredFrom(), searchable);
        AuditEventSearch search = hasText(criteria.getSearch()) ? searchOf(tenantId, criteria.getSearch().strip()) : null;
        AuditEventFilterCriteria ofWholePeople = withEveryIdOfPeople(criteria);
        AuditEventQueryFilter asked = mapper.toQueryFilter(ofWholePeople, tenantId, occurredFrom, search);
        AuditEventQueryFilter filter = withinCallerCustomers(asked);
        return signInsOnly ? filter.toBuilder().signInsOnly(true).build() : filter;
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

    private AuditEventFilterCriteria withEveryIdOfPeople(AuditEventFilterCriteria criteria) {
        AuditPersonIds ids = hasPersonTargets(criteria) ? personIds.getIfAvailable() : null;
        if (ids == null) {
            return criteria;
        }
        List<String> requestedIds = criteria.getTargetIds();
        Stream<String> requested = requestedIds.stream();
        Stream<String> idsOfPeople = requestedIds.stream()
                .map(ids::everyIdOf)
                .flatMap(List::stream);
        List<String> everyId = Stream.concat(idsOfPeople, requested)
                .distinct()
                .toList();
        return criteria.toBuilder().targetIds(everyId).build();
    }

    private static boolean hasPersonTargets(AuditEventFilterCriteria criteria) {
        List<String> targetTypes = criteria.getTargetTypes();
        List<String> targetIds = criteria.getTargetIds();
        String personType = AuditTargetType.PERSON.name();
        return !isEmpty(targetIds) && targetTypes != null && targetTypes.contains(personType);
    }

    public boolean readsSignInsTable() {
        return auditSignInsTable.isRead();
    }

    public Instant signInsSearchableFrom() {
        return clock.now().minus(auditSignInsTable.getSearchablePeriod());
    }

    private static boolean asksForSignInsOnly(AuditEventFilterCriteria criteria) {
        List<String> actions = criteria.getActions();
        return !isEmpty(actions) && AuditAction.SIGN_IN_NAMES.containsAll(actions);
    }

    private static Instant latestOf(Instant requested, Instant searchable) {
        return requested != null && requested.isAfter(searchable) ? requested : searchable;
    }

    private AuditEventSearch searchOf(String tenantId, String text) {
        List<String> deviceIds = machineRepository.findMachineIdsByName(tenantId, text);
        return AuditEventSearch.builder().text(text).deviceIds(deviceIds).build();
    }
}
