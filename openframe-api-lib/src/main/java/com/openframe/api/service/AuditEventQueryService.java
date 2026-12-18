package com.openframe.api.service;

import com.github.f4b6a3.ulid.Ulid;
import com.openframe.api.dto.GenericQueryResult;
import com.openframe.api.dto.audit.AuditEventCursors;
import com.openframe.api.dto.audit.AuditEventDetails;
import com.openframe.api.dto.audit.AuditEventFilterCriteria;
import com.openframe.api.dto.audit.AuditEventSummary;
import com.openframe.api.dto.shared.CursorPage;
import com.openframe.api.dto.shared.CursorPaginationCriteria;
import com.openframe.api.dto.shared.PageInfo;
import com.openframe.api.dto.shared.SortDirection;
import com.openframe.api.mapper.AuditEventViewMapper;
import com.openframe.audit.AuditCall;
import com.openframe.audit.AuditedMethodRunner;
import com.openframe.core.exception.NotFoundException;
import com.openframe.data.pinot.model.AuditEventProjection;
import com.openframe.data.pinot.model.AuditEventQueryFilter;
import com.openframe.data.pinot.repository.PinotAuditEventRepository;
import com.openframe.data.repository.cursor.KeysetCursor;
import com.openframe.data.service.TenantIdProvider;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static com.openframe.api.service.AuditEventQueryFilterFactory.SEARCHABLE_PERIOD;
import static com.openframe.core.exception.ErrorCode.AUDIT_EVENT_ARCHIVED;
import static com.openframe.data.document.audit.AuditAction.AUDIT_LOG_EVENT_VIEW;

@Service
@Slf4j
@RequiredArgsConstructor
@ConditionalOnProperty(name = "pinot.tables.audit-events.name")
public class AuditEventQueryService {

    private final PinotAuditEventRepository auditEventRepository;
    private final AuditEventQueryFilterFactory filterFactory;
    private final TenantIdProvider tenantIdProvider;
    private final AuditEventViewMapper mapper;
    private final AuditedMethodRunner auditedMethodRunner;

    public GenericQueryResult<AuditEventSummary> findEvents(AuditEventFilterCriteria criteria, SortDirection direction,
                                                            CursorPaginationCriteria paginationCriteria) {
        CursorPaginationCriteria pagination = paginationCriteria.normalize();
        KeysetCursor position = AuditEventCursors.parse(pagination.getCursor());
        AuditEventQueryFilter filter = filterFactory.create(criteria);
        List<AuditEventProjection> fetched =
                auditEventRepository.findEvents(filter, direction.name(), position, pagination.getLimit() + 1);
        CursorPage<AuditEventProjection> page = CursorPage.assemble(fetched, pagination);
        List<AuditEventSummary> events = page.items().stream().map(mapper::toSummary).toList();
        PageInfo pageInfo = PageInfo.builder()
                .hasNextPage(page.hasNextPage())
                .hasPreviousPage(page.hasPreviousPage())
                .startCursor(events.isEmpty() ? null : AuditEventCursors.encode(events.getFirst()))
                .endCursor(events.isEmpty() ? null : AuditEventCursors.encode(events.getLast()))
                .build();
        return GenericQueryResult.<AuditEventSummary>builder().items(events).pageInfo(pageInfo).build();
    }

    public Optional<AuditEventSummary> findSummary(String eventId) {
        return findProjection(eventId).map(mapper::toSummary);
    }

    public AuditEventDetails openEvent(String eventId) {
        return auditedMethodRunner.run(auditCallOfView(eventId), () -> getDetails(eventId));
    }

    public Optional<AuditEventDetails> viewEvent(String eventId) {
        try {
            return Optional.of(openEvent(eventId));
        } catch (NotFoundException e) {
            log.debug("Audit event {} not found", eventId);
            return Optional.empty();
        }
    }

    private AuditEventDetails getDetails(String eventId) {
        return findProjection(eventId)
                .map(mapper::toDetails)
                .orElseThrow(() -> archivedOrNotFound(eventId));
    }

    private NotFoundException archivedOrNotFound(String eventId) {
        boolean archived = Ulid.isValid(eventId)
                && Ulid.from(eventId).getInstant().isBefore(filterFactory.searchableFrom());
        return archived
                ? new NotFoundException(AUDIT_EVENT_ARCHIVED, "Audit event is older than " + SEARCHABLE_PERIOD.toDays()
                        + " days and is in the archive: " + eventId)
                : new NotFoundException("Audit event not found: " + eventId);
    }

    /** One event, as not found when it belongs to a customer outside the caller's customers. */
    private Optional<AuditEventProjection> findProjection(String eventId) {
        return auditEventRepository.findEvent(tenantIdProvider.getTenantId(), eventId, filterFactory.searchableFrom())
                .filter(event -> AuditEventQueryFilterFactory.isWithinCallerCustomers(event.getOrganizationId()));
    }

    private static AuditCall auditCallOfView(String eventId) {
        return AuditCall.of(AUDIT_LOG_EVENT_VIEW, eventId)
                .withOrganizationIdOf(result -> result instanceof AuditEventDetails event ? event.getOrganizationId() : null)
                .withDeviceIdOf(result -> result instanceof AuditEventDetails event ? event.getDeviceId() : null)
                .withDetailsFromResult(result -> result instanceof AuditEventDetails event
                        ? Map.of("action", event.getAction()) : Map.of());
    }

    public Map<String, Integer> countChildren(List<String> eventIds) {
        return auditEventRepository.countChildren(tenantIdProvider.getTenantId(), eventIds, filterFactory.searchableFrom());
    }

    public Set<String> findChainsWithFailures(List<String> rootEventIds) {
        return auditEventRepository.countFailedInChains(tenantIdProvider.getTenantId(), rootEventIds,
                filterFactory.searchableFrom()).keySet();
    }
}
