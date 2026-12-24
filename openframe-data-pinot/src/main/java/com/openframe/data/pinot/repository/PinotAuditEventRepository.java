package com.openframe.data.pinot.repository;

import com.openframe.data.pinot.model.AuditEventColumn;
import com.openframe.data.pinot.model.AuditEventProjection;
import com.openframe.data.pinot.model.AuditEventQueryFilter;
import com.openframe.data.repository.cursor.KeysetCursor;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;

public interface PinotAuditEventRepository {

    List<AuditEventProjection> findEvents(AuditEventQueryFilter filter, String sortDirection, KeysetCursor position,
                                          int limit);

    Optional<AuditEventProjection> findEvent(String tenantId, String id, Instant from);

    Optional<AuditEventProjection> findSignIn(String tenantId, String id, Instant from);

    int countEvents(AuditEventQueryFilter filter);

    Map<String, Integer> countEventsBy(AuditEventColumn column, AuditEventQueryFilter filter);

    Map<String, Integer> countChildren(String tenantId, List<String> parentEventIds, Instant from);

    Map<String, Integer> countFailedInChains(String tenantId, List<String> rootEventIds, Instant from);
}
