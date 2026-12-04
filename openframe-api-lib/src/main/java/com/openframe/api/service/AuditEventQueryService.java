package com.openframe.api.service;

import com.openframe.api.dto.GenericQueryResult;
import com.openframe.api.dto.audit.AuditEventCursors;
import com.openframe.api.dto.audit.AuditEventDetails;
import com.openframe.api.dto.audit.AuditEventFilterCriteria;
import com.openframe.api.dto.audit.AuditEventSummary;
import com.openframe.api.dto.shared.CursorPage;
import com.openframe.api.dto.shared.CursorPaginationCriteria;
import com.openframe.api.dto.shared.PageInfo;
import com.openframe.api.mapper.AuditEventViewMapper;
import com.openframe.core.exception.NotFoundException;
import com.openframe.data.pinot.model.AuditEventProjection;
import com.openframe.data.pinot.model.AuditEventQueryFilter;
import com.openframe.data.pinot.repository.PinotAuditEventRepository;
import com.openframe.data.repository.cursor.KeysetCursor;
import com.openframe.data.service.TenantIdProvider;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Map;
import java.util.Set;

@Service
@RequiredArgsConstructor
@ConditionalOnProperty(name = "pinot.tables.audit-events.name")
public class AuditEventQueryService {

    private final PinotAuditEventRepository auditEventRepository;
    private final AuditEventQueryFilterFactory filterFactory;
    private final TenantIdProvider tenantIdProvider;
    private final AuditEventViewMapper mapper;

    public GenericQueryResult<AuditEventSummary> findEvents(AuditEventFilterCriteria criteria,
                                                            CursorPaginationCriteria paginationCriteria) {
        CursorPaginationCriteria pagination = paginationCriteria.normalize();
        KeysetCursor position = AuditEventCursors.parse(pagination.getCursor());
        AuditEventQueryFilter filter = filterFactory.create(criteria);
        List<AuditEventProjection> fetched =
                auditEventRepository.findEvents(filter, position, pagination.getLimit() + 1);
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

    public AuditEventDetails getEvent(String eventId) {
        return auditEventRepository.findEvent(tenantIdProvider.getTenantId(), eventId, filterFactory.searchableFrom())
                .map(mapper::toDetails)
                .orElseThrow(() -> new NotFoundException("Audit event not found: " + eventId));
    }

    public Map<String, Integer> countChildren(List<String> eventIds) {
        return auditEventRepository.countChildren(tenantIdProvider.getTenantId(), eventIds, filterFactory.searchableFrom());
    }

    public Set<String> findChainsWithFailures(List<String> rootEventIds) {
        return auditEventRepository.countFailedInChains(tenantIdProvider.getTenantId(), rootEventIds,
                filterFactory.searchableFrom()).keySet();
    }
}
